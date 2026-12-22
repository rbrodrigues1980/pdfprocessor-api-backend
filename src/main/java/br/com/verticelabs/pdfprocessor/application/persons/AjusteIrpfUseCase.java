package br.com.verticelabs.pdfprocessor.application.persons;

import br.com.verticelabs.pdfprocessor.application.consolidation.ConsolidationUseCase;
import br.com.verticelabs.pdfprocessor.application.painel.PainelEstudoFila;
import br.com.verticelabs.pdfprocessor.application.incometax.AjusteManualIrpfResolver;
import br.com.verticelabs.pdfprocessor.application.incometax.IrpfResultadoPorDestinoCalculator;
import br.com.verticelabs.pdfprocessor.application.incometax.IrpfResultadoPorDestinoCalculator.ImpostoSobreBase;
import br.com.verticelabs.pdfprocessor.application.tributacao.IrSimuladorMotorService;
import br.com.verticelabs.pdfprocessor.application.tributacao.IrTributacaoService;
import br.com.verticelabs.pdfprocessor.application.tributacao.dto.ModeloTributacaoResultDTO;
import br.com.verticelabs.pdfprocessor.application.tributacao.dto.SimuladorIrpfRequest;
import br.com.verticelabs.pdfprocessor.application.tributacao.dto.SimuladorIrpfResponse;
import br.com.verticelabs.pdfprocessor.domain.exceptions.DocumentNotFoundException;
import br.com.verticelabs.pdfprocessor.domain.exceptions.ForbiddenOperationException;
import br.com.verticelabs.pdfprocessor.domain.model.CampoAjusteIrpf;
import br.com.verticelabs.pdfprocessor.domain.model.DestinoAjusteIrpf;
import br.com.verticelabs.pdfprocessor.domain.model.DocumentType;
import br.com.verticelabs.pdfprocessor.domain.model.IrParametrosAnuais;
import br.com.verticelabs.pdfprocessor.domain.model.IrTabelaTributacao;
import br.com.verticelabs.pdfprocessor.domain.model.IrpfDeclaracaoData;
import br.com.verticelabs.pdfprocessor.domain.model.PayrollDocument;
import br.com.verticelabs.pdfprocessor.domain.model.Person;
import br.com.verticelabs.pdfprocessor.domain.repository.PayrollDocumentRepository;
import br.com.verticelabs.pdfprocessor.infrastructure.excel.ExcelIrpfDeducoesResumoDTO;
import br.com.verticelabs.pdfprocessor.infrastructure.excel.ExcelIrpfDeducoesResumoHelper;
import br.com.verticelabs.pdfprocessor.infrastructure.excel.ExcelIrpfSimulacaoMapper;
import br.com.verticelabs.pdfprocessor.infrastructure.excel.ExcelResumoGeralHelper;
import br.com.verticelabs.pdfprocessor.infrastructure.excel.PrevComplPlanilhaHelper;
import br.com.verticelabs.pdfprocessor.infrastructure.security.ReactiveSecurityContextHelper;
import br.com.verticelabs.pdfprocessor.interfaces.persons.dto.AjusteIrpfCampoDto;
import br.com.verticelabs.pdfprocessor.interfaces.persons.dto.AjusteIrpfPreviewRequest;
import br.com.verticelabs.pdfprocessor.interfaces.persons.dto.AjusteIrpfResponse;
import br.com.verticelabs.pdfprocessor.interfaces.persons.dto.AjusteIrpfSaveRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Slf4j
@Service
@RequiredArgsConstructor
public class AjusteIrpfUseCase {

    private static final RoundingMode RM = RoundingMode.HALF_UP;
    private static final String TIPO_ANUAL = "ANUAL";

    private final GetPersonByIdUseCase getPersonByIdUseCase;
    private final PayrollDocumentRepository documentRepository;
    private final ConsolidationUseCase consolidationUseCase;
    private final IrTributacaoService tributacaoService;
    private final IrSimuladorMotorService simuladorMotorService;
    private final IrpfResultadoPorDestinoCalculator resultadoPorDestinoCalculator;
    private final ExcelIrpfSimulacaoMapper excelIrpfSimulacaoMapper;
    private final ExcelIrpfDeducoesResumoHelper deducoesResumoHelper;
    private final ExcelResumoGeralHelper resumoGeralHelper;
    private final PainelEstudoFila painelEstudoFila;

    public Mono<AjusteIrpfResponse> carregar(String personId, String anoCalendario, String destinoRaw) {
        DestinoAjusteIrpf destino = destinoRaw != null && !destinoRaw.isBlank()
                ? DestinoAjusteIrpf.from(destinoRaw)
                : DestinoAjusteIrpf.SIMULACAO;
        return exigirAdministrador()
                .then(getPersonByIdUseCase.execute(personId))
                .flatMap(person -> listarDeclaracoes(person)
                        .flatMap(anos -> {
                            String ano = resolverAno(anoCalendario, anos);
                            return documentoDoAno(person, ano)
                                    .flatMap(doc -> {
                                        IrpfDeclaracaoData data = doc.getIrpfData();
                                        AjusteManualIrpfResolver.migrarLegado(data);
                                        Map<CampoAjusteIrpf, BigDecimal> ov =
                                                AjusteManualIrpfResolver.mapa(data, destino);
                                        return montarRespostaComCalculo(
                                                person, anos, ano, data.getExercicio(), destino, data, ov);
                                    });
                        }));
    }

    public Mono<AjusteIrpfResponse> salvar(String personId, AjusteIrpfSaveRequest request) {
        DestinoAjusteIrpf destino = DestinoAjusteIrpf.from(request.getDestino());
        String ano = anoObrigatorio(request.getAnoCalendario());
        return exigirAdministrador()
                .then(getPersonByIdUseCase.execute(personId))
                .flatMap(person -> declaracoesDoAno(person, ano)
                        .flatMap(docs -> {
                            Map<CampoAjusteIrpf, BigDecimal> campos = parseCampos(request.getCampos());
                            // Campo exclusivo da Simulação — não persiste no Entregue.
                            if (destino == DestinoAjusteIrpf.DECLARACAO_ENTREGUE) {
                                campos.remove(CampoAjusteIrpf.RENDIMENTOS_EXIG_SUSPENSA_DEPOSITO);
                            }
                            for (PayrollDocument doc : docs) {
                                IrpfDeclaracaoData data = doc.getIrpfData();
                                AjusteManualIrpfResolver.migrarLegado(data);
                                if (Boolean.TRUE.equals(request.getLimpar())) {
                                    AjusteManualIrpfResolver.limparDestino(data, destino);
                                } else {
                                    AjusteManualIrpfResolver.salvarLote(data, destino, campos);
                                }
                            }
                            return Flux.fromIterable(docs)
                                    .flatMap(documentRepository::save)
                                    .then(Mono.fromRunnable(() -> painelEstudoFila.enfileirarPessoa(person.getId())))
                                    .then(listarDeclaracoes(person))
                                    .flatMap(anos -> {
                                        IrpfDeclaracaoData data = docs.get(0).getIrpfData();
                                        Map<CampoAjusteIrpf, BigDecimal> ov =
                                                AjusteManualIrpfResolver.mapa(data, destino);
                                        return montarRespostaComCalculo(
                                                person, anos, ano, data.getExercicio(), destino, data, ov);
                                    });
                        }));
    }

    public Mono<AjusteIrpfResponse> preview(String personId, AjusteIrpfPreviewRequest request) {
        DestinoAjusteIrpf destino = DestinoAjusteIrpf.from(request.getDestino());
        String ano = anoObrigatorio(request.getAnoCalendario());
        Map<CampoAjusteIrpf, BigDecimal> draft = parseCampos(request.getCampos());
        return exigirAdministrador()
                .then(getPersonByIdUseCase.execute(personId))
                .flatMap(person -> documentoDoAno(person, ano)
                        .flatMap(doc -> listarDeclaracoes(person)
                                .flatMap(anos -> {
                                    IrpfDeclaracaoData original = doc.getIrpfData();
                                    AjusteManualIrpfResolver.migrarLegado(original);
                                    IrpfDeclaracaoData draftData = copiarComAjustes(original);
                                    AjusteManualIrpfResolver.salvarLote(draftData, destino, draft);
                                    return montarRespostaComCalculo(
                                            person, anos, ano, original.getExercicio(),
                                            destino, original, draft);
                                })));
    }

    /**
     * Calcula base (sem overrides manuais) e efetivo (com overrides) e monta a resposta.
     * Assim cada destino expõe sua própria base (ex.: prev. complementar 22.908 vs 24.759).
     */
    private Mono<AjusteIrpfResponse> montarRespostaComCalculo(
            Person person,
            List<AjusteIrpfResponse.DeclaracaoAno> anos,
            String ano,
            String exercicio,
            DestinoAjusteIrpf destino,
            IrpfDeclaracaoData fonte,
            Map<CampoAjusteIrpf, BigDecimal> overrides) {

        Integer anoInt = Integer.parseInt(ano);
        Mono<BigDecimal> prevComplPlanilhaMono = destino == DestinoAjusteIrpf.SIMULACAO
                ? carregarPrevComplPlanilha(person, ano, fonte)
                : Mono.just(BigDecimal.ZERO);

        return Mono.zip(
                        tributacaoService.buscarFaixas(anoInt, TIPO_ANUAL).collectList(),
                        tributacaoService.buscarParametros(anoInt, TIPO_ANUAL)
                                .defaultIfEmpty(new IrParametrosAnuais()),
                        prevComplPlanilhaMono)
                .map(tuple -> {
                    List<IrTabelaTributacao> faixas = tuple.getT1();
                    IrParametrosAnuais params = tuple.getT2();
                    BigDecimal prevComplPlanilha = tuple.getT3();

                    IrpfDeclaracaoData semOverrides = copiarComAjustes(fonte);
                    AjusteManualIrpfResolver.limparDestino(semOverrides, destino);
                    IrpfDeclaracaoData aplicadaBase = AjusteManualIrpfResolver.aplicar(semOverrides, destino);
                    Map<CampoAjusteIrpf, BigDecimal> baseCalc =
                            calcularCampos(aplicadaBase, destino, semOverrides, faixas, params, prevComplPlanilha);

                    IrpfDeclaracaoData comOverrides = copiarComAjustes(fonte);
                    if (overrides != null && !overrides.isEmpty()) {
                        AjusteManualIrpfResolver.salvarLote(comOverrides, destino, overrides);
                    }
                    IrpfDeclaracaoData aplicadaEfetiva = AjusteManualIrpfResolver.aplicar(comOverrides, destino);
                    Map<CampoAjusteIrpf, BigDecimal> efetivoCalc =
                            calcularCampos(aplicadaEfetiva, destino, comOverrides, faixas, params, prevComplPlanilha);

                    Map<CampoAjusteIrpf, BigDecimal> ovEfetivos =
                            AjusteManualIrpfResolver.mapa(comOverrides, destino);

                    return montarResposta(person, anos, ano, exercicio, destino, fonte,
                            ovEfetivos, baseCalc, efetivoCalc);
                });
    }

    /**
     * Mesma base de prev. complementar da simulação do Excel:
     * contracheques/ficha + pagamentos cód. 36/37/38 externos.
     */
    private Mono<BigDecimal> carregarPrevComplPlanilha(
            Person person, String ano, IrpfDeclaracaoData declaracao) {
        return consolidationUseCase
                .consolidate(person.getCpf(), person.getTenantId(), null, null)
                .map(consolidated ->
                        PrevComplPlanilhaHelper.calcularPrevComplSimulacao(consolidated, ano, declaracao))
                .doOnNext(v -> log.info(
                        "Prev. complementar planilha pessoa {} ano {}: {}",
                        person.getId(), ano, v))
                .onErrorResume(err -> {
                    log.warn(
                            "Falha ao consolidar prev. complementar planilha pessoa {} ano {}: {}",
                            person.getId(), ano, err.toString());
                    return Mono.just(BigDecimal.ZERO);
                })
                .defaultIfEmpty(BigDecimal.ZERO);
    }

    private static IrpfDeclaracaoData copiarComAjustes(IrpfDeclaracaoData original) {
        return original.toBuilder()
                .ajustesManuais(original.getAjustesManuais() != null
                        ? new ArrayList<>(original.getAjustesManuais())
                        : new ArrayList<>())
                .build();
    }

    private Map<CampoAjusteIrpf, BigDecimal> calcularCampos(
            IrpfDeclaracaoData aplicada,
            DestinoAjusteIrpf destino,
            IrpfDeclaracaoData comOverrides,
            List<IrTabelaTributacao> faixas,
            IrParametrosAnuais params,
            BigDecimal prevComplPlanilha) {

        Map<CampoAjusteIrpf, BigDecimal> out = new EnumMap<>(CampoAjusteIrpf.class);

        // Mesmo contrato do Excel: simulação recebe prev. da planilha com preferir=true;
        // override manual (se houver) já está em aplicada via aplicar()/ajusteSimulacaoPrevComplementar.
        BigDecimal prevParaMapper = destino == DestinoAjusteIrpf.SIMULACAO ? nvl(prevComplPlanilha) : null;
        boolean preferirPlanilha = destino == DestinoAjusteIrpf.SIMULACAO;

        SimuladorIrpfRequest req = excelIrpfSimulacaoMapper.fromDeclaracao(
                aplicada, prevParaMapper, preferirPlanilha);
        req.setInssDomesticoComoCreditoImposto(true);
        if (AjusteManualIrpfResolver.override(comOverrides, destino, CampoAjusteIrpf.PREV_COMPLEMENTAR) != null) {
            req.setPrevidenciaPrivadaSemTeto(true);
        }

        SimuladorIrpfResponse response = simuladorMotorService.simular(req, faixas, params);
        boolean entregueSimplificado = destino == DestinoAjusteIrpf.DECLARACAO_ENTREGUE
                && ExcelIrpfDeducoesResumoHelper.isSimplificado(aplicada);
        boolean forcarDeducoesLegais = entregueSimplificado
                && AjusteManualIrpfResolver.temOverrideDeducaoLegal(comOverrides, destino);
        boolean usarModeloSimplificado = entregueSimplificado && !forcarDeducoesLegais;
        ModeloTributacaoResultDTO modelo = usarModeloSimplificado && response.getModeloSimplificado() != null
                ? response.getModeloSimplificado()
                : response.getModeloCompleto();

        Map<CampoAjusteIrpf, BigDecimal> ovMap = AjusteManualIrpfResolver.mapa(comOverrides, destino);
        ExcelIrpfDeducoesResumoDTO deducoes = destino == DestinoAjusteIrpf.DECLARACAO_ENTREGUE
                ? deducoesResumoHelper.montarConformeDeclaracao(aplicada, forcarDeducoesLegais, ovMap)
                : deducoesResumoHelper.montar(aplicada, req, prevParaMapper, params, ovMap);

        out.put(CampoAjusteIrpf.TOTAL_RENDIMENTOS, nvl(aplicada.getRendimentosTributaveisTotal()));
        // Só Simulação: valor efetivo do campo manual (base = 0).
        if (destino == DestinoAjusteIrpf.SIMULACAO) {
            out.put(
                    CampoAjusteIrpf.RENDIMENTOS_EXIG_SUSPENSA_DEPOSITO,
                    nvl(AjusteManualIrpfResolver.override(
                            comOverrides, destino, CampoAjusteIrpf.RENDIMENTOS_EXIG_SUSPENSA_DEPOSITO)));
        }
        out.put(CampoAjusteIrpf.PREV_OFICIAL_PUBLICA, deducoes.getPrevOficialPublica());
        out.put(CampoAjusteIrpf.PREV_OFICIAL_RRA, deducoes.getPrevOficialRra());
        out.put(CampoAjusteIrpf.PREV_COMPLEMENTAR, deducoes.getPrevComplementarPrivadaEfetiva());
        out.put(CampoAjusteIrpf.DEDUCAO_DEPENDENTES, deducoes.getDependentes());
        out.put(CampoAjusteIrpf.DESPESAS_INSTRUCAO, deducoes.getDespesasInstrucao());
        out.put(CampoAjusteIrpf.DESPESAS_MEDICAS, deducoes.getDespesasMedicas());
        out.put(CampoAjusteIrpf.PENSAO_JUDICIAL, deducoes.getPensaoJudicial());
        out.put(CampoAjusteIrpf.PENSAO_ESCRITURA, deducoes.getPensaoEscritura());
        out.put(CampoAjusteIrpf.PENSAO_JUDICIAL_RRA, deducoes.getPensaoJudicialRra());
        out.put(CampoAjusteIrpf.LIVRO_CAIXA, deducoes.getLivroCaixa());
        out.put(CampoAjusteIrpf.DESCONTO_SIMPLIFICADO, nvl(aplicada.getDescontoSimplificado()));
        out.put(CampoAjusteIrpf.TOTAL_DEDUCOES, deducoes.getTotalDeducoes());

        BigDecimal base = nvl(aplicada.getRendimentosTributaveisTotal())
                .subtract(nvl(deducoes.getTotalDeducoes())).max(BigDecimal.ZERO).setScale(2, RM);
        if (usarModeloSimplificado) {
            // Espelho RFB: base = rendimentos − Desconto Simplificado.
            base = nvl(aplicada.getRendimentosTributaveisTotal())
                    .subtract(nvl(aplicada.getDescontoSimplificado())).max(BigDecimal.ZERO).setScale(2, RM);
        }
        ImpostoSobreBase impostoSobreBase = resultadoPorDestinoCalculator.reconciliarImpostoSobreBase(
                base, modelo, req, faixas, params,
                IrpfResultadoPorDestinoCalculator.incentivoOverride(comOverrides, destino, entregueSimplificado));
        BigDecimal credito = nvl(modelo.getCreditoInssDomestico());
        BigDecimal rra = nvl(aplicada.getImpostoSobreRRA());
        BigDecimal lei = nvl(aplicada.getImpostoSobreLei14754());
        BigDecimal totalDevido = nvl(impostoSobreBase.impostoDevidoII()).add(rra).add(lei).setScale(2, RM);

        out.put(CampoAjusteIrpf.BASE_CALCULO, base);
        out.put(CampoAjusteIrpf.IMPOSTO_DEVIDO, impostoSobreBase.impostoDevido());
        out.put(CampoAjusteIrpf.DEDUCAO_INCENTIVO, impostoSobreBase.deducaoIncentivo());
        out.put(CampoAjusteIrpf.IMPOSTO_DEVIDO_I, impostoSobreBase.impostoDevidoI());
        out.put(CampoAjusteIrpf.PREV_EMPREGADOR_DOMESTICO, credito);
        out.put(CampoAjusteIrpf.IMPOSTO_DEVIDO_II, impostoSobreBase.impostoDevidoII());
        out.put(CampoAjusteIrpf.IMPOSTO_DEVIDO_RRA, rra);
        out.put(CampoAjusteIrpf.IMPOSTO_LEI_14754, lei);
        out.put(CampoAjusteIrpf.ALIQUOTA_EFETIVA, impostoSobreBase.aliquotaEfetiva());
        out.put(CampoAjusteIrpf.TOTAL_IMPOSTO_DEVIDO, totalDevido);

        BigDecimal totalPago = somarImpostoPago(aplicada);
        BigDecimal deposito = AjusteManualIrpfResolver.override(
                comOverrides, destino, CampoAjusteIrpf.IMPOSTO_DEPOSITO_JUDICIAL_CIVEL);
        if (deposito != null) {
            totalPago = totalPago.add(deposito);
        }
        out.put(CampoAjusteIrpf.TOTAL_IMPOSTO_PAGO, totalPago.setScale(2, RM));

        ExcelResumoGeralHelper.ResultadoBloco2Simulacao resultado =
                resumoGeralHelper.calcularResultadoPositivoDeTotais(totalPago, totalDevido);
        out.put(CampoAjusteIrpf.IMPOSTO_A_RESTITUIR, resultado.restituir());
        out.put(CampoAjusteIrpf.SALDO_IMPOSTO_A_PAGAR, resultado.saldoPagar());
        return out;
    }

    /**
     * Vigente exibido no formulário.
     * Campo editável com override próprio usa o valor digitado.
     * Sem override próprio, usa o recálculo ({@code efetivoCalc}) para que mudar qualquer
     * rendimento atualize total, teto de 12% da previdência complementar, base e imposto.
     */
    static BigDecimal valorEfetivoExibido(
            CampoAjusteIrpf campo,
            BigDecimal valorAjuste,
            BigDecimal valorOriginal,
            BigDecimal pdfOriginal,
            Map<CampoAjusteIrpf, BigDecimal> baseCalc,
            Map<CampoAjusteIrpf, BigDecimal> efetivoCalc) {
        if (campo.isEditavel() && valorAjuste != null) {
            return valorAjuste;
        }
        if (efetivoCalc != null && efetivoCalc.containsKey(campo)) {
            return efetivoCalc.get(campo);
        }
        if (!campo.isEditavel() && baseCalc != null && baseCalc.containsKey(campo)) {
            return baseCalc.get(campo);
        }
        if (campo.isEditavel()) {
            return valorOriginal;
        }
        return pdfOriginal;
    }

    private AjusteIrpfResponse montarResposta(
            Person person,
            List<AjusteIrpfResponse.DeclaracaoAno> anos,
            String ano,
            String exercicio,
            DestinoAjusteIrpf destino,
            IrpfDeclaracaoData original,
            Map<CampoAjusteIrpf, BigDecimal> overrides,
            Map<CampoAjusteIrpf, BigDecimal> baseCalc,
            Map<CampoAjusteIrpf, BigDecimal> efetivoCalc) {

        List<AjusteIrpfCampoDto> campos = new ArrayList<>();
        for (CampoAjusteIrpf campo : CampoAjusteIrpf.values()) {
            BigDecimal pdfOriginal = AjusteManualIrpfResolver.lerOriginal(original, campo);
            BigDecimal valorAjuste = overrides != null ? overrides.get(campo) : null;

            // Base do destino: cálculo sem override (ex. simulação com aproveitamento) ou PDF
            BigDecimal valorOriginal = baseCalc != null && baseCalc.containsKey(campo)
                    ? baseCalc.get(campo)
                    : pdfOriginal;

            BigDecimal valorEfetivo = valorEfetivoExibido(
                    campo, valorAjuste, valorOriginal, pdfOriginal, baseCalc, efetivoCalc);

            campos.add(AjusteIrpfCampoDto.builder()
                    .campo(campo.name())
                    .area(campo.getArea().name())
                    .rotuloArea(campo.getArea().getRotulo())
                    .rotulo(campo.getRotulo())
                    .editavel(campo.isEditavel())
                    .calculado(!campo.isEditavel())
                    .valorOriginal(valorOriginal)
                    .valorAjuste(campo.isEditavel() ? valorAjuste : null)
                    .valorEfetivo(valorEfetivo)
                    .build());
        }

        return AjusteIrpfResponse.builder()
                .personId(person.getId())
                .nome(person.getNome())
                .cpf(person.getCpf())
                .declaracoes(anos)
                .anoCalendario(ano)
                .exercicio(exercicio)
                .tipoTributacao(original != null ? original.getTipoTributacao() : null)
                .destino(destino.name())
                .campos(campos)
                .build();
    }

    private Map<CampoAjusteIrpf, BigDecimal> parseCampos(Map<String, BigDecimal> raw) {
        Map<CampoAjusteIrpf, BigDecimal> map = new EnumMap<>(CampoAjusteIrpf.class);
        if (raw == null) {
            return map;
        }
        for (Map.Entry<String, BigDecimal> e : raw.entrySet()) {
            if (e.getKey() == null) {
                continue;
            }
            CampoAjusteIrpf campo = CampoAjusteIrpf.from(e.getKey());
            if (!campo.isEditavel()) {
                throw new IllegalArgumentException("Campo não editável: " + campo.name());
            }
            if (e.getValue() != null) {
                if (e.getValue().compareTo(BigDecimal.ZERO) < 0) {
                    throw new IllegalArgumentException("Valor não pode ser negativo: " + campo.name());
                }
                map.put(campo, e.getValue().setScale(2, RM));
            } else {
                map.put(campo, null);
            }
        }
        return map;
    }

    private Mono<List<AjusteIrpfResponse.DeclaracaoAno>> listarDeclaracoes(Person person) {
        return documentRepository.findByTenantIdAndCpf(person.getTenantId(), person.getCpf())
                .filter(this::ehDeclaracao)
                .collectList()
                .map(docs -> {
                    Map<String, AjusteIrpfResponse.DeclaracaoAno> map = new LinkedHashMap<>();
                    docs.stream()
                            .sorted(Comparator.comparing(d -> d.getIrpfData().getAnoCalendario()))
                            .forEach(d -> {
                                String ano = d.getIrpfData().getAnoCalendario().trim();
                                map.putIfAbsent(ano, AjusteIrpfResponse.DeclaracaoAno.builder()
                                        .anoCalendario(ano)
                                        .exercicio(d.getIrpfData().getExercicio())
                                        .build());
                            });
                    return new ArrayList<>(map.values());
                });
    }

    private Mono<List<PayrollDocument>> declaracoesDoAno(Person person, String ano) {
        return documentRepository.findByTenantIdAndCpf(person.getTenantId(), person.getCpf())
                .filter(this::ehDeclaracao)
                .filter(doc -> ano.equals(doc.getIrpfData().getAnoCalendario().trim()))
                .collectList()
                .flatMap(docs -> docs.isEmpty()
                        ? Mono.error(new DocumentNotFoundException(
                                "Nenhuma declaração de IR do ano-calendário " + ano))
                        : Mono.just(docs));
    }

    private Mono<PayrollDocument> documentoDoAno(Person person, String ano) {
        return declaracoesDoAno(person, ano).map(list -> list.get(0));
    }

    private String resolverAno(String solicitado, List<AjusteIrpfResponse.DeclaracaoAno> anos) {
        if (anos == null || anos.isEmpty()) {
            throw new DocumentNotFoundException("Nenhuma declaração de IR encontrada para a pessoa");
        }
        if (solicitado != null && !solicitado.isBlank()) {
            String ano = solicitado.trim();
            boolean ok = anos.stream().anyMatch(a -> ano.equals(a.getAnoCalendario()));
            if (!ok) {
                throw new DocumentNotFoundException("Nenhuma declaração de IR do ano-calendário " + ano);
            }
            return ano;
        }
        return anos.get(anos.size() - 1).getAnoCalendario();
    }

    private boolean ehDeclaracao(PayrollDocument doc) {
        return doc.getTipo() == DocumentType.INCOME_TAX
                && doc.getIrpfData() != null
                && doc.getIrpfData().getAnoCalendario() != null
                && !doc.getIrpfData().getAnoCalendario().isBlank();
    }

    private static String anoObrigatorio(String ano) {
        if (ano == null || ano.isBlank()) {
            throw new IllegalArgumentException("Ano-calendário é obrigatório");
        }
        return ano.trim();
    }

    private static BigDecimal somarImpostoPago(IrpfDeclaracaoData data) {
        return nvl(data.getImpostoRetidoFonteTitular())
                .add(nvl(data.getImpostoRetidoDependentes()))
                .add(nvl(data.getCarneLeaoTitular()))
                .add(nvl(data.getCarneLeaoDependentes()))
                .add(nvl(data.getImpostoComplementar()))
                .add(nvl(data.getImpostoPagoExterior()))
                .add(nvl(data.getImpostoRetidoFonteLei11033()))
                .add(nvl(data.getImpostoRetidoRRA()))
                .setScale(2, RM);
    }

    private static BigDecimal nvl(BigDecimal v) {
        return v != null ? v : BigDecimal.ZERO;
    }

    private Mono<Void> exigirAdministrador() {
        return Mono.zip(
                        ReactiveSecurityContextHelper.isSuperAdmin().onErrorReturn(false),
                        ReactiveSecurityContextHelper.isTenantAdmin().onErrorReturn(false))
                .flatMap(roles -> Boolean.TRUE.equals(roles.getT1()) || Boolean.TRUE.equals(roles.getT2())
                        ? Mono.empty()
                        : Mono.error(new ForbiddenOperationException(
                                "Apenas administradores podem informar ajustes de IRPF")));
    }
}

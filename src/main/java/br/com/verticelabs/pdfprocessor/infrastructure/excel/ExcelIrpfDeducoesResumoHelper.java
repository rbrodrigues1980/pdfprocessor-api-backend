package br.com.verticelabs.pdfprocessor.infrastructure.excel;

import br.com.verticelabs.pdfprocessor.application.incometax.IrpfPrevidenciaOficialResolver;
import br.com.verticelabs.pdfprocessor.application.tributacao.IrPagamentosDeducaoAggregator;
import br.com.verticelabs.pdfprocessor.application.tributacao.IrSimuladorMotorService;
import br.com.verticelabs.pdfprocessor.application.tributacao.dto.DeducoesPagamentosDTO;
import br.com.verticelabs.pdfprocessor.application.tributacao.dto.SimuladorIrpfRequest;
import br.com.verticelabs.pdfprocessor.domain.model.CampoAjusteIrpf;
import br.com.verticelabs.pdfprocessor.domain.model.IrParametrosAnuais;
import br.com.verticelabs.pdfprocessor.domain.model.IrpfDeclaracaoData;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Map;

/**
 * Monta valores da seção DEDUÇÕES (labels RESUMO IRPF) para simulação Completa com planilha.
 */
@Component
@RequiredArgsConstructor
public class ExcelIrpfDeducoesResumoHelper {

    private static final BigDecimal PGBL_LIMITE_PCT = new BigDecimal("0.12");
    private static final RoundingMode RM = RoundingMode.HALF_UP;

    private final IrSimuladorMotorService motorService;
    private final IrPagamentosDeducaoAggregator pagamentosAggregator;

    /**
     * Monta deduções espelhando a declaração entregue (valores do PDF, sem motor/planilha).
     * <p>
     * SIMPLIFICADO: total = Desconto Simplificado do Resumo RFB (não soma deduções legais).
     * COMPLETO: soma das deduções legais constantes na declaração.
     */
    public ExcelIrpfDeducoesResumoDTO montarConformeDeclaracao(IrpfDeclaracaoData data) {
        return montarConformeDeclaracao(data, false, null);
    }

    /**
     * @param forcarDeducoesLegais quando true (ex.: Simplificado com override de dedução legal),
     *                             publica e soma as linhas legais efetivas em vez do atalho DS.
     */
    public ExcelIrpfDeducoesResumoDTO montarConformeDeclaracao(
            IrpfDeclaracaoData data, boolean forcarDeducoesLegais) {
        return montarConformeDeclaracao(data, forcarDeducoesLegais, null);
    }

    /**
     * @param overrides quando informado, PREV_OFICIAL_* (incl. 0) prevalece sobre a re-soma das fontes.
     */
    public ExcelIrpfDeducoesResumoDTO montarConformeDeclaracao(
            IrpfDeclaracaoData data,
            boolean forcarDeducoesLegais,
            Map<CampoAjusteIrpf, BigDecimal> overrides) {
        BigDecimal rendimentos = nvl(data != null ? data.getRendimentosTributaveisTotal() : null);
        BigDecimal limite12 = rendimentos.multiply(PGBL_LIMITE_PCT).setScale(2, RM);

        if (isSimplificado(data) && !forcarDeducoesLegais) {
            BigDecimal descontoSimplificado = nvl(data.getDescontoSimplificado()).setScale(2, RM);
            return ExcelIrpfDeducoesResumoDTO.builder()
                    .prevOficialPublica(BigDecimal.ZERO)
                    .prevOficialRra(BigDecimal.ZERO)
                    .prevComplementarPrivadaEfetiva(BigDecimal.ZERO)
                    .prevComplementarPlanilhaBruta(BigDecimal.ZERO)
                    .dependentes(BigDecimal.ZERO)
                    .despesasInstrucao(BigDecimal.ZERO)
                    .despesasMedicas(BigDecimal.ZERO)
                    .pensaoJudicial(BigDecimal.ZERO)
                    .pensaoEscritura(BigDecimal.ZERO)
                    .pensaoJudicialRra(BigDecimal.ZERO)
                    .livroCaixa(BigDecimal.ZERO)
                    .totalDeducoes(descontoSimplificado)
                    .inssDomesticoCredito(BigDecimal.ZERO)
                    .limite12PctRendimentos(limite12)
                    .build();
        }

        BigDecimal prevOficial = IrpfPrevidenciaOficialResolver.resolver(data);
        BigDecimal prevOficialRra = nvl(data.getContribuicaoPrevidenciaOficialRra());
        // Override (incl. 0) não pode ser sobrescrito pela soma das fontes PJ.
        if (overrides != null) {
            prevOficial = overrideOu(overrides, CampoAjusteIrpf.PREV_OFICIAL_PUBLICA, prevOficial);
            prevOficialRra = overrideOu(overrides, CampoAjusteIrpf.PREV_OFICIAL_RRA, prevOficialRra);
        }
        BigDecimal prevCompl = nvl(data.getContribuicaoPrevidenciaPrivada());
        BigDecimal dependentes = nvl(data.getDeducaoDependentes());
        BigDecimal instrucao = nvl(data.getDespesasInstrucao());
        BigDecimal medicas = nvl(data.getDespesasMedicas());
        BigDecimal pensaoJudicial = nvl(data.getPensaoAlimenticiaJudicial());
        BigDecimal pensaoEscritura = nvl(data.getPensaoAlimenticiaEscrituraPublica());
        BigDecimal pensaoJudicialRra = nvl(data.getPensaoAlimenticiaJudicialRra());
        BigDecimal livroCaixa = nvl(data.getLivroCaixa());

        BigDecimal total = prevOficial
                .add(prevOficialRra)
                .add(prevCompl)
                .add(dependentes)
                .add(instrucao)
                .add(medicas)
                .add(pensaoJudicial)
                .add(pensaoEscritura)
                .add(pensaoJudicialRra)
                .add(livroCaixa)
                .setScale(2, RM);

        return ExcelIrpfDeducoesResumoDTO.builder()
                .prevOficialPublica(prevOficial)
                .prevOficialRra(prevOficialRra)
                .prevComplementarPrivadaEfetiva(prevCompl)
                .prevComplementarPlanilhaBruta(prevCompl)
                .dependentes(dependentes)
                .despesasInstrucao(instrucao)
                .despesasMedicas(medicas)
                .pensaoJudicial(pensaoJudicial)
                .pensaoEscritura(pensaoEscritura)
                .pensaoJudicialRra(pensaoJudicialRra)
                .livroCaixa(livroCaixa)
                .totalDeducoes(total)
                .inssDomesticoCredito(BigDecimal.ZERO)
                .limite12PctRendimentos(limite12)
                .build();
    }

    /** Qualquer cadastro com tributação Simplificada (Resumo RFB). */
    public static boolean isSimplificado(IrpfDeclaracaoData data) {
        if (data == null || data.getTipoTributacao() == null) {
            return false;
        }
        return data.getTipoTributacao().toUpperCase().contains("SIMPLIFICADO");
    }

    public ExcelIrpfDeducoesResumoDTO montar(
            IrpfDeclaracaoData data,
            SimuladorIrpfRequest request,
            BigDecimal prevComplementarPlanilha,
            IrParametrosAnuais params) {
        return montar(data, request, prevComplementarPlanilha, params, null);
    }

    /**
     * @param overrides quando informado, cada dedução legal com override prevalece sobre
     *                  agregação/request (médicas, pensões, etc.) e entra no total.
     */
    public ExcelIrpfDeducoesResumoDTO montar(
            IrpfDeclaracaoData data,
            SimuladorIrpfRequest request,
            BigDecimal prevComplementarPlanilha,
            IrParametrosAnuais params,
            Map<CampoAjusteIrpf, BigDecimal> overrides) {

        BigDecimal rendimentos = nvl(data.getRendimentosTributaveisTotal());
        BigDecimal limite12 = rendimentos.multiply(PGBL_LIMITE_PCT).setScale(2, RM);

        BigDecimal prevOficial = data.getAjusteSimulacaoPrevOficialPublica() != null
                ? data.getAjusteSimulacaoPrevOficialPublica()
                : IrpfPrevidenciaOficialResolver.resolver(data);
        BigDecimal prevOficialRra = data.getAjusteSimulacaoPrevOficialRra() != null
                ? data.getAjusteSimulacaoPrevOficialRra()
                : nvl(data.getContribuicaoPrevidenciaOficialRra());
        BigDecimal prevComplBruta;
        BigDecimal prevComplEfetiva;
        if (data.getAjusteSimulacaoPrevComplementar() != null) {
            prevComplBruta = data.getAjusteSimulacaoPrevComplementar();
            prevComplEfetiva = prevComplBruta.setScale(2, RM);
        } else {
            prevComplBruta = nvl(request.getPrevidenciaPrivada());
            if (prevComplBruta.compareTo(BigDecimal.ZERO) <= 0) {
                prevComplBruta = nvl(prevComplementarPlanilha);
            }
            prevComplEfetiva = motorService.calcularPgblEfetivo(prevComplBruta, rendimentos);
        }

        BigDecimal dependentes = resolverDependentes(request, data, params);
        BigDecimal instrucao = resolverInstrucao(request, data, params);
        BigDecimal medicas = valorOuFallback(request.getDespesasMedicas(), data.getDespesasMedicas());
        DeducoesPagamentosDTO agg = pagamentosAggregator.aggregate(data.getPagamentosEfetuados(), data);
        BigDecimal pensaoJudicial = resolverPensaoJudicial(data, agg);
        BigDecimal pensaoEscritura = resolverPensaoEscritura(data, agg);
        BigDecimal pensaoJudicialRra = nvl(data.getPensaoAlimenticiaJudicialRra());
        BigDecimal livroCaixa = nvl(data.getLivroCaixa());
        BigDecimal inssCredito = motorService.calcularInssDomesticoCredito(request, params);

        // Overrides digitados prevalecem sobre agregação/request (ex.: médicas menores que o granular).
        if (overrides != null) {
            prevOficial = overrideOu(overrides, CampoAjusteIrpf.PREV_OFICIAL_PUBLICA, prevOficial);
            prevOficialRra = overrideOu(overrides, CampoAjusteIrpf.PREV_OFICIAL_RRA, prevOficialRra);
            if (overrides.get(CampoAjusteIrpf.PREV_COMPLEMENTAR) != null) {
                prevComplBruta = overrides.get(CampoAjusteIrpf.PREV_COMPLEMENTAR);
                prevComplEfetiva = prevComplBruta.setScale(2, RM);
            }
            dependentes = overrideOu(overrides, CampoAjusteIrpf.DEDUCAO_DEPENDENTES, dependentes);
            instrucao = overrideOu(overrides, CampoAjusteIrpf.DESPESAS_INSTRUCAO, instrucao);
            medicas = overrideOu(overrides, CampoAjusteIrpf.DESPESAS_MEDICAS, medicas);
            pensaoJudicial = overrideOu(overrides, CampoAjusteIrpf.PENSAO_JUDICIAL, pensaoJudicial);
            pensaoEscritura = overrideOu(overrides, CampoAjusteIrpf.PENSAO_ESCRITURA, pensaoEscritura);
            pensaoJudicialRra = overrideOu(overrides, CampoAjusteIrpf.PENSAO_JUDICIAL_RRA, pensaoJudicialRra);
            livroCaixa = overrideOu(overrides, CampoAjusteIrpf.LIVRO_CAIXA, livroCaixa);
        }

        BigDecimal total = prevOficial
                .add(prevOficialRra)
                .add(prevComplEfetiva)
                .add(dependentes)
                .add(instrucao)
                .add(medicas)
                .add(pensaoJudicial)
                .add(pensaoEscritura)
                .add(pensaoJudicialRra)
                .add(livroCaixa)
                .setScale(2, RM);

        return ExcelIrpfDeducoesResumoDTO.builder()
                .prevOficialPublica(prevOficial)
                .prevOficialRra(prevOficialRra)
                .prevComplementarPrivadaEfetiva(prevComplEfetiva)
                .prevComplementarPlanilhaBruta(prevComplBruta)
                .dependentes(dependentes)
                .despesasInstrucao(instrucao)
                .despesasMedicas(medicas)
                .pensaoJudicial(pensaoJudicial)
                .pensaoEscritura(pensaoEscritura)
                .pensaoJudicialRra(pensaoJudicialRra)
                .livroCaixa(livroCaixa)
                .totalDeducoes(total)
                .inssDomesticoCredito(inssCredito)
                .limite12PctRendimentos(limite12)
                .build();
    }

    private static BigDecimal overrideOu(
            Map<CampoAjusteIrpf, BigDecimal> overrides, CampoAjusteIrpf campo, BigDecimal atual) {
        BigDecimal ov = overrides.get(campo);
        return ov != null ? ov.setScale(2, RM) : atual;
    }

    private BigDecimal resolverDependentes(
            SimuladorIrpfRequest request, IrpfDeclaracaoData data, IrParametrosAnuais params) {
        if (request.getDeducaoDependentesDeclarada() != null
                && request.getDeducaoDependentesDeclarada().compareTo(BigDecimal.ZERO) > 0) {
            return request.getDeducaoDependentesDeclarada();
        }
        if (nvl(data.getDeducaoDependentes()).compareTo(BigDecimal.ZERO) > 0) {
            return data.getDeducaoDependentes();
        }
        if (nvl(data.getTotalDeducaoDependentes()).compareTo(BigDecimal.ZERO) > 0) {
            return data.getTotalDeducaoDependentes();
        }
        int qtd = request.getQtdDependentes() != null ? request.getQtdDependentes() : 0;
        if (qtd > 0 && params != null && params.getDeducaoDependente() != null) {
            return params.getDeducaoDependente().multiply(BigDecimal.valueOf(qtd)).setScale(2, RM);
        }
        return BigDecimal.ZERO;
    }

    private BigDecimal resolverInstrucao(
            SimuladorIrpfRequest request, IrpfDeclaracaoData data, IrParametrosAnuais params) {
        BigDecimal granular = somarInstrucaoRequest(request);
        if (granular.compareTo(BigDecimal.ZERO) > 0 && params != null) {
            return motorService.calcularEducacaoEfetiva(request, nvl(params.getLimiteInstrucao()));
        }
        if (request.getDespesasInstrucaoDeclarada() != null
                && request.getDespesasInstrucaoDeclarada().compareTo(BigDecimal.ZERO) > 0) {
            return request.getDespesasInstrucaoDeclarada();
        }
        if (granular.compareTo(BigDecimal.ZERO) > 0) {
            return granular;
        }
        return nvl(data.getDespesasInstrucao());
    }

    private BigDecimal somarInstrucaoRequest(SimuladorIrpfRequest request) {
        BigDecimal total = nvl(request.getDespesasInstrucaoTitular());
        if (request.getDespesasInstrucaoDependentes() != null) {
            for (BigDecimal v : request.getDespesasInstrucaoDependentes()) {
                total = total.add(nvl(v));
            }
        }
        if (request.getDespesasInstrucaoAlimentandos() != null) {
            for (BigDecimal v : request.getDespesasInstrucaoAlimentandos()) {
                total = total.add(nvl(v));
            }
        }
        return total;
    }

    /**
     * Códigos 30 e 31. Com pagamentos granulares e sem esses códigos, fica zero:
     * o código 33 não pode cair nesta linha.
     */
    private BigDecimal resolverPensaoJudicial(IrpfDeclaracaoData data, DeducoesPagamentosDTO agg) {
        if (agg.isFonteGranular()) {
            return nvl(agg.getPensaoAlimenticia());
        }
        return nvl(data.getPensaoAlimenticiaJudicial());
    }

    /**
     * Códigos 33 e 34 quando houver pagamento. Senão, o valor do resumo.
     * Pagamento e resumo do mesmo valor não se somam.
     */
    private BigDecimal resolverPensaoEscritura(IrpfDeclaracaoData data, DeducoesPagamentosDTO agg) {
        if (agg.isFonteGranular() && nvl(agg.getPensaoEscritura()).compareTo(BigDecimal.ZERO) > 0) {
            return agg.getPensaoEscritura();
        }
        return nvl(data.getPensaoAlimenticiaEscrituraPublica());
    }

    private BigDecimal valorOuFallback(BigDecimal preferido, BigDecimal fallback) {
        if (preferido != null && preferido.compareTo(BigDecimal.ZERO) > 0) {
            return preferido;
        }
        return nvl(fallback);
    }

    private BigDecimal nvl(BigDecimal v) {
        return v != null ? v : BigDecimal.ZERO;
    }
}

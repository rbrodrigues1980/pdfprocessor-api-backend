package br.com.verticelabs.pdfprocessor.application.incometax;

import br.com.verticelabs.pdfprocessor.application.tributacao.IrCalculoProgressivoService;
import br.com.verticelabs.pdfprocessor.application.tributacao.IrSimuladorMotorService;
import br.com.verticelabs.pdfprocessor.application.tributacao.dto.ModeloTributacaoResultDTO;
import br.com.verticelabs.pdfprocessor.application.tributacao.dto.ResultadoCalculoIrpfDTO;
import br.com.verticelabs.pdfprocessor.application.tributacao.dto.SimuladorIrpfRequest;
import br.com.verticelabs.pdfprocessor.application.tributacao.dto.SimuladorIrpfResponse;
import br.com.verticelabs.pdfprocessor.domain.model.CampoAjusteIrpf;
import br.com.verticelabs.pdfprocessor.domain.model.DestinoAjusteIrpf;
import br.com.verticelabs.pdfprocessor.domain.model.InformeRendimentosData;
import br.com.verticelabs.pdfprocessor.domain.model.IrParametrosAnuais;
import br.com.verticelabs.pdfprocessor.domain.model.IrTabelaTributacao;
import br.com.verticelabs.pdfprocessor.domain.model.IrpfDeclaracaoData;
import br.com.verticelabs.pdfprocessor.domain.model.InformeRendimentosData.InformacaoComplementarJudiciaria;
import br.com.verticelabs.pdfprocessor.infrastructure.excel.ExcelIrpfDeducoesResumoDTO;
import br.com.verticelabs.pdfprocessor.infrastructure.excel.ExcelIrpfDeducoesResumoHelper;
import br.com.verticelabs.pdfprocessor.infrastructure.excel.ExcelIrpfSimulacaoMapper;
import br.com.verticelabs.pdfprocessor.infrastructure.excel.ExcelResumoGeralHelper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

/**
 * Recalcula imposto devido/pago/resultado por destino (ENTREGUE ou SIMULACAO),
 * alinhado à tela de ajustes manuais — incluindo overrides em {@code ajustesManuais}.
 */
@Component
@RequiredArgsConstructor
public class IrpfResultadoPorDestinoCalculator {

    private static final RoundingMode RM = RoundingMode.HALF_UP;
    /** Truncamento SERPRO/Excel no Imposto I após incentivo. */
    private static final RoundingMode RM_IMPOSTO = RoundingMode.DOWN;
    private static final BigDecimal ZERO = BigDecimal.ZERO;

    private final IrSimuladorMotorService simuladorMotorService;
    private final IrCalculoProgressivoService calculoProgressivoService;
    private final ExcelIrpfSimulacaoMapper excelIrpfSimulacaoMapper;
    private final ExcelIrpfDeducoesResumoHelper deducoesResumoHelper;

    /**
     * Imposto (e derivados) alinhados à base de cálculo exibida (helper de deduções).
     */
    public record ImpostoSobreBase(
            BigDecimal impostoDevido,
            BigDecimal deducaoIncentivo,
            BigDecimal impostoDevidoI,
            BigDecimal impostoDevidoII,
            BigDecimal aliquotaEfetiva) {
    }

    /**
     * Snapshot recalculado de um destino (linhas efetivas + totais de imposto/resultado).
     */
    public record CalculoDestino(
            DestinoAjusteIrpf destino,
            IrpfDeclaracaoData aplicada,
            ExcelIrpfDeducoesResumoDTO deducoes,
            BigDecimal baseCalculo,
            BigDecimal impostoDevido,
            BigDecimal deducaoIncentivo,
            BigDecimal impostoDevidoI,
            BigDecimal creditoInssDomestico,
            BigDecimal impostoDevidoII,
            BigDecimal impostoRra,
            BigDecimal impostoLei14754,
            BigDecimal aliquotaEfetiva,
            BigDecimal totalImpostoDevido,
            BigDecimal totalImpostoPago,
            BigDecimal impostoRestituir,
            BigDecimal saldoImpostoPagar) {

        public BigDecimal valorPositivoResultado() {
            if (impostoRestituir != null && impostoRestituir.compareTo(ZERO) > 0) {
                return impostoRestituir;
            }
            if (saldoImpostoPagar != null && saldoImpostoPagar.compareTo(ZERO) > 0) {
                return saldoImpostoPagar;
            }
            return ZERO.setScale(2, RM);
        }

        public ExcelResumoGeralHelper.ResultadoBloco2Simulacao resultado() {
            return new ExcelResumoGeralHelper.ResultadoBloco2Simulacao(
                    nvl(impostoRestituir).setScale(2, RM),
                    nvl(saldoImpostoPagar).setScale(2, RM),
                    valorPositivoResultado().setScale(2, RM));
        }
    }

    public CalculoDestino calcular(
            IrpfDeclaracaoData original,
            DestinoAjusteIrpf destino,
            BigDecimal prevComplPlanilha,
            List<IrTabelaTributacao> faixas,
            IrParametrosAnuais params) {
        return calcular(original, destino, prevComplPlanilha, faixas, params, null);
    }

    public CalculoDestino calcular(
            IrpfDeclaracaoData original,
            DestinoAjusteIrpf destino,
            BigDecimal prevComplPlanilha,
            List<IrTabelaTributacao> faixas,
            IrParametrosAnuais params,
            InformeRendimentosData informeRendimentos) {

        if (original == null || destino == null) {
            throw new IllegalArgumentException("Declaração e destino são obrigatórios");
        }
        AjusteManualIrpfResolver.migrarLegado(original);

        IrpfDeclaracaoData aplicada = destino == DestinoAjusteIrpf.SIMULACAO
                ? AjusteSimulacaoIrpf.paraSimulacao(original)
                : AjusteSimulacaoIrpf.paraDeclaracaoEntregue(original);

        BigDecimal prevParaMapper = destino == DestinoAjusteIrpf.SIMULACAO ? nvl(prevComplPlanilha) : null;
        boolean preferirPlanilha = destino == DestinoAjusteIrpf.SIMULACAO;

        SimuladorIrpfRequest req = excelIrpfSimulacaoMapper.fromDeclaracao(
                aplicada, prevParaMapper, preferirPlanilha);
        req.setInssDomesticoComoCreditoImposto(true);
        if (AjusteManualIrpfResolver.override(original, destino, CampoAjusteIrpf.PREV_COMPLEMENTAR) != null) {
            req.setPrevidenciaPrivadaSemTeto(true);
        }

        List<IrTabelaTributacao> faixasSafe = faixas != null ? faixas : List.of();
        SimuladorIrpfResponse response = simuladorMotorService.simular(req, faixasSafe, params);

        // ENTREGUE Simplificado sem override legal: espelha Resumo RFB (Desconto Simplificado).
        // Com override de dedução legal / SIMULAÇÃO / Completo: soma linhas efetivas.
        boolean entregueSimplificado = destino == DestinoAjusteIrpf.DECLARACAO_ENTREGUE
                && ExcelIrpfDeducoesResumoHelper.isSimplificado(aplicada);
        boolean forcarDeducoesLegais = entregueSimplificado
                && AjusteManualIrpfResolver.temOverrideDeducaoLegal(original, destino);
        boolean usarModeloSimplificado = entregueSimplificado && !forcarDeducoesLegais;
        ModeloTributacaoResultDTO modelo = usarModeloSimplificado && response.getModeloSimplificado() != null
                ? response.getModeloSimplificado()
                : response.getModeloCompleto();

        var ovMap = AjusteManualIrpfResolver.mapa(original, destino);
        ExcelIrpfDeducoesResumoDTO deducoes = destino == DestinoAjusteIrpf.DECLARACAO_ENTREGUE
                ? deducoesResumoHelper.montarConformeDeclaracao(aplicada, forcarDeducoesLegais, ovMap)
                : deducoesResumoHelper.montar(aplicada, req, prevParaMapper, params, ovMap);

        BigDecimal base = nvl(aplicada.getRendimentosTributaveisTotal())
                .subtract(nvl(deducoes.getTotalDeducoes())).max(ZERO).setScale(2, RM);
        if (usarModeloSimplificado) {
            // Defesa: base = rendimentos − Desconto Simplificado do próprio documento.
            base = nvl(aplicada.getRendimentosTributaveisTotal())
                    .subtract(nvl(aplicada.getDescontoSimplificado())).max(ZERO).setScale(2, RM);
        }
        ImpostoSobreBase impostoSobreBase = reconciliarImpostoSobreBase(
                base, modelo, req, faixasSafe, params,
                incentivoOverride(original, destino, entregueSimplificado));
        BigDecimal credito = nvl(modelo.getCreditoInssDomestico());
        BigDecimal rra = nvl(aplicada.getImpostoSobreRRA());
        BigDecimal lei = nvl(aplicada.getImpostoSobreLei14754());
        BigDecimal totalDevido = nvl(impostoSobreBase.impostoDevidoII()).add(rra).add(lei).setScale(2, RM);

        BigDecimal totalPago = somarImpostoPagoLinhas(aplicada);
        BigDecimal deposito = AjusteManualIrpfResolver.override(
                original, destino, CampoAjusteIrpf.IMPOSTO_DEPOSITO_JUDICIAL_CIVEL);
        if (deposito != null) {
            totalPago = totalPago.add(deposito);
        }
        BigDecimal irrfJudicial = somarIrrfDepositoJudicial(informeRendimentos);
        if (irrfJudicial.compareTo(ZERO) > 0) {
            totalPago = totalPago.add(irrfJudicial);
        }
        totalPago = totalPago.setScale(2, RM);

        ExcelResumoGeralHelper.ResultadoBloco2Simulacao resultado =
                resultadoDeTotais(totalPago, totalDevido);

        return new CalculoDestino(
                destino,
                aplicada,
                deducoes,
                base,
                impostoSobreBase.impostoDevido(),
                impostoSobreBase.deducaoIncentivo(),
                impostoSobreBase.impostoDevidoI(),
                credito,
                impostoSobreBase.impostoDevidoII(),
                rra,
                lei,
                impostoSobreBase.aliquotaEfetiva(),
                totalDevido,
                totalPago,
                resultado.restituir(),
                resultado.saldoPagar());
    }

    /**
     * Quando a base exibida (rendimentos − deduções do helper) diverge da base interna do motor,
     * recalcula imposto na tabela progressiva sobre a base exibida — mesmo reconcile do Excel.
     */
    public ImpostoSobreBase reconciliarImpostoSobreBase(
            BigDecimal baseExibida,
            ModeloTributacaoResultDTO modelo,
            SimuladorIrpfRequest req,
            List<IrTabelaTributacao> faixas,
            IrParametrosAnuais params) {
        return reconciliarImpostoSobreBase(baseExibida, modelo, req, faixas, params, null);
    }

    /**
     * @param incentivoOverride dedução de incentivo digitada (inclusive 0); {@code null} = calcular pelas doações
     */
    public ImpostoSobreBase reconciliarImpostoSobreBase(
            BigDecimal baseExibida,
            ModeloTributacaoResultDTO modelo,
            SimuladorIrpfRequest req,
            List<IrTabelaTributacao> faixas,
            IrParametrosAnuais params,
            BigDecimal incentivoOverride) {

        BigDecimal base = nvl(baseExibida).setScale(2, RM);
        BigDecimal credito = modelo != null ? nvl(modelo.getCreditoInssDomestico()) : ZERO;
        BigDecimal baseMotor = modelo != null ? modelo.getBaseCalculo() : null;
        boolean divergente = modelo == null
                || baseMotor == null
                || baseMotor.compareTo(base) != 0;
        boolean simplificado = modelo != null && "SIMPLIFICADO".equals(modelo.getTipo());
        if (incentivoOverride == null && simplificado) {
            incentivoOverride = ZERO;
        }

        if (!divergente && incentivoOverride == null) {
            BigDecimal impostoI = modelo.getImpostoDevidoFinal();
            BigDecimal impostoII = modelo.getImpostoDevidoII() != null
                    ? modelo.getImpostoDevidoII()
                    : impostoI;
            return new ImpostoSobreBase(
                    modelo.getImpostoDevidoAposReducao(),
                    nvl(modelo.getDeducoesEspeciais()),
                    impostoI,
                    impostoII,
                    modelo.getAliquotaEfetiva());
        }
        if (!divergente) {
            BigDecimal imposto = nvl(modelo.getImpostoDevidoAposReducao());
            return comIncentivo(imposto, incentivoOverride, credito, modelo.getAliquotaEfetiva());
        }

        BigDecimal imposto = ZERO.setScale(2, RM_IMPOSTO);
        BigDecimal aliquota = ZERO.setScale(2, RM_IMPOSTO);
        List<IrTabelaTributacao> faixasSafe = faixas != null ? faixas : List.of();
        if (base.compareTo(ZERO) > 0 && !faixasSafe.isEmpty()) {
            ResultadoCalculoIrpfDTO progressivo = calculoProgressivoService.calcular(
                    faixasSafe, base, ZERO, ZERO, params);
            imposto = nvl(progressivo.getImpostoDevido()).setScale(2, RM_IMPOSTO);
            aliquota = nvl(progressivo.getAliquotaEfetiva()).setScale(2, RM_IMPOSTO);
        }

        BigDecimal incentivo = incentivoOverride != null
                ? incentivoOverride
                : req != null
                        ? nvl(simuladorMotorService.calcularDoacoesEfetivas(imposto, req).totalEfetivo())
                        : ZERO;
        return comIncentivo(imposto, incentivo, credito, aliquota);
    }

    private static ImpostoSobreBase comIncentivo(
            BigDecimal imposto, BigDecimal incentivo, BigDecimal credito, BigDecimal aliquota) {
        BigDecimal incentivoEscala = nvl(incentivo).setScale(2, RM);
        BigDecimal impostoI = nvl(imposto).subtract(incentivoEscala).max(ZERO).setScale(2, RM_IMPOSTO);
        BigDecimal impostoII = credito.compareTo(ZERO) > 0
                ? impostoI.subtract(credito).max(ZERO).setScale(2, RM_IMPOSTO)
                : impostoI;
        return new ImpostoSobreBase(imposto, incentivoEscala, impostoI, impostoII, aliquota);
    }

    /**
     * Override digitado de Dedução de incentivo; declaração entregue no Simplificado não admite
     * incentivo, mesmo quando o cálculo é forçado nas deduções legais.
     */
    public static BigDecimal incentivoOverride(
            IrpfDeclaracaoData comOverrides, DestinoAjusteIrpf destino, boolean entregueSimplificado) {
        BigDecimal ov = AjusteManualIrpfResolver.override(comOverrides, destino, CampoAjusteIrpf.DEDUCAO_INCENTIVO);
        if (ov == null && entregueSimplificado) {
            return ZERO;
        }
        return ov;
    }

    public static ExcelResumoGeralHelper.ResultadoBloco2Simulacao resultadoDeTotais(
            BigDecimal totalPago, BigDecimal totalDevido) {
        BigDecimal restituir = nvl(totalPago).subtract(nvl(totalDevido));
        BigDecimal saldoPagar = nvl(totalDevido).subtract(nvl(totalPago));
        if (restituir.compareTo(ZERO) > 0) {
            return new ExcelResumoGeralHelper.ResultadoBloco2Simulacao(
                    restituir.setScale(2, RM),
                    ZERO.setScale(2, RM),
                    restituir.setScale(2, RM));
        }
        BigDecimal saldoPositivo = saldoPagar.max(ZERO).setScale(2, RM);
        return new ExcelResumoGeralHelper.ResultadoBloco2Simulacao(
                ZERO.setScale(2, RM),
                saldoPositivo,
                saldoPositivo);
    }

    static BigDecimal somarIrrfDepositoJudicial(InformeRendimentosData informe) {
        if (informe == null || informe.getInformacoesComplementares() == null) {
            return ZERO.setScale(2, RM);
        }
        BigDecimal sum = ZERO;
        for (InformacaoComplementarJudiciaria info : informe.getInformacoesComplementares()) {
            if (info == null) {
                continue;
            }
            BigDecimal irrf = nvl(info.getIrrf());
            BigDecimal irrf13 = nvl(info.getIrrf13());
            if (irrf.compareTo(ZERO) > 0) {
                sum = sum.add(irrf);
            }
            if (irrf13.compareTo(ZERO) > 0) {
                sum = sum.add(irrf13);
            }
        }
        return sum.setScale(2, RM);
    }

    /**
     * Soma as linhas de imposto pago efetivas (após overrides), sem short-circuit em
     * {@code impostoPagoTotal} do PDF — igual à tela de ajustes.
     */
    public static BigDecimal somarImpostoPagoLinhas(IrpfDeclaracaoData data) {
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
        return v != null ? v : ZERO;
    }
}

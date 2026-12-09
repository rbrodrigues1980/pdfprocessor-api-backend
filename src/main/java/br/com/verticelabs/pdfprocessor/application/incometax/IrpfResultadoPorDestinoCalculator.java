package br.com.verticelabs.pdfprocessor.application.incometax;

import br.com.verticelabs.pdfprocessor.application.tributacao.IrSimuladorMotorService;
import br.com.verticelabs.pdfprocessor.application.tributacao.dto.ModeloTributacaoResultDTO;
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
    private static final BigDecimal ZERO = BigDecimal.ZERO;

    private final IrSimuladorMotorService simuladorMotorService;
    private final ExcelIrpfSimulacaoMapper excelIrpfSimulacaoMapper;
    private final ExcelIrpfDeducoesResumoHelper deducoesResumoHelper;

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
        ModeloTributacaoResultDTO modelo = response.getModeloCompleto();

        ExcelIrpfDeducoesResumoDTO deducoes = destino == DestinoAjusteIrpf.DECLARACAO_ENTREGUE
                ? deducoesResumoHelper.montarConformeDeclaracao(aplicada)
                : deducoesResumoHelper.montar(aplicada, req, prevParaMapper, params);

        BigDecimal base = nvl(aplicada.getRendimentosTributaveisTotal())
                .subtract(nvl(deducoes.getTotalDeducoes())).max(ZERO).setScale(2, RM);
        BigDecimal imposto = modelo.getImpostoDevidoAposReducao();
        BigDecimal incentivo = nvl(modelo.getDeducoesEspeciais());
        BigDecimal impostoI = modelo.getImpostoDevidoFinal();
        BigDecimal credito = nvl(modelo.getCreditoInssDomestico());
        BigDecimal impostoII = modelo.getImpostoDevidoII() != null
                ? modelo.getImpostoDevidoII()
                : impostoI;
        BigDecimal rra = nvl(aplicada.getImpostoSobreRRA());
        BigDecimal lei = nvl(aplicada.getImpostoSobreLei14754());
        BigDecimal totalDevido = nvl(impostoII).add(rra).add(lei).setScale(2, RM);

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
                imposto,
                incentivo,
                impostoI,
                credito,
                impostoII,
                rra,
                lei,
                modelo.getAliquotaEfetiva(),
                totalDevido,
                totalPago,
                resultado.restituir(),
                resultado.saldoPagar());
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

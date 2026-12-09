package br.com.verticelabs.pdfprocessor.infrastructure.excel;

import br.com.verticelabs.pdfprocessor.application.incometax.AjusteManualIrpfResolver;
import br.com.verticelabs.pdfprocessor.application.incometax.IrpfResultadoPorDestinoCalculator;
import br.com.verticelabs.pdfprocessor.domain.model.CampoAjusteIrpf;
import br.com.verticelabs.pdfprocessor.domain.model.DestinoAjusteIrpf;
import br.com.verticelabs.pdfprocessor.domain.model.IrParametrosAnuais;
import br.com.verticelabs.pdfprocessor.domain.model.IrTabelaTributacao;
import br.com.verticelabs.pdfprocessor.domain.model.IrpfDeclaracaoData;
import br.com.verticelabs.pdfprocessor.infrastructure.config.IrTributacaoParametrosUtil;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DisplayName("Ajustes manuais refletem no Resumo Geral")
class ExcelResumoGeralAjustesManuaisTest {

    private ExcelResumoGeralHelper resumoHelper;
    private IrpfResultadoPorDestinoCalculator calculator;
    private IrParametrosAnuais params;
    private List<IrTabelaTributacao> faixas;

    @BeforeEach
    void setUp() {
        var motor = ExcelResumoGeralTestSupport.novoMotor();
        var mapper = ExcelResumoGeralTestSupport.novoMapper();
        calculator = ExcelResumoGeralTestSupport.novoCalculator(motor, mapper);
        resumoHelper = ExcelResumoGeralTestSupport.novoResumoHelper(motor, mapper);
        params = IrParametrosAnuais.builder()
                .deducaoDependente(new BigDecimal("2275.08"))
                .limiteInstrucao(new BigDecimal("3561.50"))
                .limiteDescontoSimplificado(new BigDecimal("16754.34"))
                .limiteInssDomestico(IrTributacaoParametrosUtil.limiteInssDomestico(2016))
                .build();
        faixas = List.of(
                IrTabelaTributacao.builder()
                        .anoCalendario(2016)
                        .tipoIncidencia("ANUAL")
                        .faixa(1)
                        .limiteInferior(BigDecimal.ZERO)
                        .limiteSuperior(new BigDecimal("22847.76"))
                        .aliquota(BigDecimal.ZERO)
                        .deducao(BigDecimal.ZERO)
                        .build(),
                IrTabelaTributacao.builder()
                        .anoCalendario(2016)
                        .tipoIncidencia("ANUAL")
                        .faixa(2)
                        .limiteInferior(new BigDecimal("22847.77"))
                        .limiteSuperior(new BigDecimal("33919.80"))
                        .aliquota(new BigDecimal("0.075"))
                        .deducao(new BigDecimal("1713.58"))
                        .build(),
                IrTabelaTributacao.builder()
                        .anoCalendario(2016)
                        .tipoIncidencia("ANUAL")
                        .faixa(3)
                        .limiteInferior(new BigDecimal("33919.81"))
                        .limiteSuperior(new BigDecimal("45012.60"))
                        .aliquota(new BigDecimal("0.15"))
                        .deducao(new BigDecimal("4257.57"))
                        .build(),
                IrTabelaTributacao.builder()
                        .anoCalendario(2016)
                        .tipoIncidencia("ANUAL")
                        .faixa(4)
                        .limiteInferior(new BigDecimal("45012.61"))
                        .limiteSuperior(new BigDecimal("55976.16"))
                        .aliquota(new BigDecimal("0.225"))
                        .deducao(new BigDecimal("7633.51"))
                        .build(),
                IrTabelaTributacao.builder()
                        .anoCalendario(2016)
                        .tipoIncidencia("ANUAL")
                        .faixa(5)
                        .limiteInferior(new BigDecimal("55976.17"))
                        .limiteSuperior(null)
                        .aliquota(new BigDecimal("0.275"))
                        .deducao(new BigDecimal("10432.32"))
                        .build());
    }

    private IrpfDeclaracaoData baseDeclaracao() {
        return IrpfDeclaracaoData.builder()
                .anoCalendario("2016")
                .exercicio("2017")
                .tipoTributacao("COMPLETO")
                .rendimentosTributaveisTitularPJ(new BigDecimal("200000.00"))
                .rendimentosTributaveisTotal(new BigDecimal("200000.00"))
                .contribuicaoPrevidenciaPrivada(new BigDecimal("5000.00"))
                .despesasMedicas(new BigDecimal("10000.00"))
                .impostoRetidoFonteTitular(new BigDecimal("40000.00"))
                .impostoPagoTotal(new BigDecimal("40000.00"))
                .impostoRestituir(BigDecimal.ZERO)
                .saldoImpostoPagar(new BigDecimal("15000.00"))
                .build();
    }

    @Test
    @DisplayName("Override ENTREGUE em IRRF altera coluna B (não fica preso ao saldo do PDF)")
    void overrideEntregueAlteraColunaB() {
        IrpfDeclaracaoData data = baseDeclaracao();
        Map<CampoAjusteIrpf, BigDecimal> campos = new EnumMap<>(CampoAjusteIrpf.class);
        campos.put(CampoAjusteIrpf.IRRF_TITULAR, new BigDecimal("55000.00"));
        AjusteManualIrpfResolver.salvarLote(data, DestinoAjusteIrpf.DECLARACAO_ENTREGUE, campos);

        ExcelResumoGeralLinhaDTO semAjuste = resumoHelper.montarLinha(
                "2016", baseDeclaracao(), BigDecimal.ZERO, faixas, params);
        ExcelResumoGeralLinhaDTO comAjuste = resumoHelper.montarLinha(
                "2016", data, BigDecimal.ZERO, faixas, params);

        assertTrue(
                comAjuste.getValorDeclaracao().compareTo(semAjuste.getValorDeclaracao()) != 0
                        || !java.util.Objects.equals(
                                comAjuste.getOrigemValorDeclaracao(), semAjuste.getOrigemValorDeclaracao()),
                () -> "Coluna B deveria mudar com override de IRRF. sem="
                        + semAjuste.getValorDeclaracao() + " com=" + comAjuste.getValorDeclaracao());
    }

    @Test
    @DisplayName("Override SIMULACAO em despesas médicas altera coluna C / principal")
    void overrideSimulacaoAlteraColunaC() {
        IrpfDeclaracaoData data = baseDeclaracao();
        BigDecimal prevPlanilha = new BigDecimal("20000.00");

        ExcelResumoGeralLinhaDTO semAjuste = resumoHelper.montarLinha(
                "2016", data, prevPlanilha, faixas, params);

        Map<CampoAjusteIrpf, BigDecimal> campos = new EnumMap<>(CampoAjusteIrpf.class);
        campos.put(CampoAjusteIrpf.DESPESAS_MEDICAS, new BigDecimal("40000.00"));
        AjusteManualIrpfResolver.salvarLote(data, DestinoAjusteIrpf.SIMULACAO, campos);

        ExcelResumoGeralLinhaDTO comAjuste = resumoHelper.montarLinha(
                "2016", data, prevPlanilha, faixas, params);

        assertTrue(
                comAjuste.getValorSimulacao().compareTo(semAjuste.getValorSimulacao()) != 0
                        || comAjuste.getPrincipal().compareTo(semAjuste.getPrincipal()) != 0,
                () -> "Coluna C/principal deveria mudar. semSim="
                        + semAjuste.getValorSimulacao()
                        + " comSim=" + comAjuste.getValorSimulacao()
                        + " semPrinc=" + semAjuste.getPrincipal()
                        + " comPrinc=" + comAjuste.getPrincipal());
    }

    @Test
    @DisplayName("Total imposto pago soma linhas (não usa impostoPagoTotal do PDF)")
    void totalPagoSomaLinhas() {
        IrpfDeclaracaoData data = baseDeclaracao();
        Map<CampoAjusteIrpf, BigDecimal> campos = new EnumMap<>(CampoAjusteIrpf.class);
        campos.put(CampoAjusteIrpf.IRRF_TITULAR, new BigDecimal("1234.56"));
        AjusteManualIrpfResolver.salvarLote(data, DestinoAjusteIrpf.SIMULACAO, campos);

        IrpfDeclaracaoData aplicada = AjusteManualIrpfResolver.aplicar(data, DestinoAjusteIrpf.SIMULACAO);
        BigDecimal total = resumoHelper.calcularTotalImpostoPagoDeclaracao(aplicada);

        assertEquals(0, new BigDecimal("1234.56").compareTo(total));
        assertTrue(total.compareTo(data.getImpostoPagoTotal()) != 0);
    }

    @Test
    @DisplayName("Calculator ENTREGUE e SIMULACAO produzem resultados distintos com override só na simulação")
    void calculatorDestinosIsolados() {
        IrpfDeclaracaoData data = baseDeclaracao();
        Map<CampoAjusteIrpf, BigDecimal> campos = new EnumMap<>(CampoAjusteIrpf.class);
        campos.put(CampoAjusteIrpf.DESPESAS_MEDICAS, new BigDecimal("50000.00"));
        AjusteManualIrpfResolver.salvarLote(data, DestinoAjusteIrpf.SIMULACAO, campos);

        var entregue = calculator.calcular(
                data, DestinoAjusteIrpf.DECLARACAO_ENTREGUE, BigDecimal.ZERO, faixas, params);
        var simulacao = calculator.calcular(
                data, DestinoAjusteIrpf.SIMULACAO, new BigDecimal("20000.00"), faixas, params);

        assertTrue(
                entregue.saldoImpostoPagar().compareTo(simulacao.saldoImpostoPagar()) != 0
                        || entregue.impostoRestituir().compareTo(simulacao.impostoRestituir()) != 0,
                "Resultados por destino deveriam diferir com override só na simulação");
    }
}

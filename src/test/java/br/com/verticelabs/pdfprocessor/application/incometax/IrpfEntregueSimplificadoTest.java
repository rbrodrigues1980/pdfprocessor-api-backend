package br.com.verticelabs.pdfprocessor.application.incometax;

import br.com.verticelabs.pdfprocessor.application.tributacao.IrCalculoProgressivoService;
import br.com.verticelabs.pdfprocessor.application.tributacao.IrDoacoesDeducaoCalculator;
import br.com.verticelabs.pdfprocessor.application.tributacao.IrPagamentosDeducaoAggregator;
import br.com.verticelabs.pdfprocessor.application.tributacao.IrSimuladorMotorService;
import br.com.verticelabs.pdfprocessor.domain.model.DestinoAjusteIrpf;
import br.com.verticelabs.pdfprocessor.domain.model.IrParametrosAnuais;
import br.com.verticelabs.pdfprocessor.domain.model.IrTabelaTributacao;
import br.com.verticelabs.pdfprocessor.domain.model.IrpfDeclaracaoData;
import br.com.verticelabs.pdfprocessor.infrastructure.config.IrTributacaoParametrosUtil;
import br.com.verticelabs.pdfprocessor.infrastructure.excel.ExcelIrpfDeducoesResumoHelper;
import br.com.verticelabs.pdfprocessor.infrastructure.excel.ExcelIrpfSimulacaoMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DisplayName("ENTREGUE Simplificado espelha Resumo RFB (genérico)")
class IrpfEntregueSimplificadoTest {

    private IrpfResultadoPorDestinoCalculator calculator;
    private ExcelIrpfDeducoesResumoHelper deducoesHelper;
    private IrParametrosAnuais params;
    private List<IrTabelaTributacao> faixas;

    @BeforeEach
    void setUp() {
        IrCalculoProgressivoService progressivo = new IrCalculoProgressivoService();
        IrSimuladorMotorService motor = new IrSimuladorMotorService(progressivo, new IrDoacoesDeducaoCalculator());
        ExcelIrpfSimulacaoMapper mapper = new ExcelIrpfSimulacaoMapper(new IrPagamentosDeducaoAggregator());
        deducoesHelper = new ExcelIrpfDeducoesResumoHelper(motor, new IrPagamentosDeducaoAggregator());
        calculator = new IrpfResultadoPorDestinoCalculator(motor, progressivo, mapper, deducoesHelper);
        params = IrParametrosAnuais.builder()
                .deducaoDependente(new BigDecimal("2275.08"))
                .limiteInstrucao(new BigDecimal("3561.50"))
                .limiteDescontoSimplificado(new BigDecimal("16754.34"))
                .limiteInssDomestico(IrTributacaoParametrosUtil.limiteInssDomestico(2016))
                .build();
        faixas = List.of(
                faixa(1, "0", "22847.76", "0", "0"),
                faixa(2, "22847.77", "33919.80", "0.075", "1713.58"),
                faixa(3, "33919.81", "45012.60", "0.15", "4257.57"),
                faixa(4, "45012.61", "55976.16", "0.225", "7633.51"),
                faixa(5, "55976.17", null, "0.275", "10432.32"));
    }

    private static IrTabelaTributacao faixa(int n, String inf, String sup, String aliq, String ded) {
        return IrTabelaTributacao.builder()
                .anoCalendario(2016)
                .tipoIncidencia("ANUAL")
                .faixa(n)
                .limiteInferior(new BigDecimal(inf))
                .limiteSuperior(sup != null ? new BigDecimal(sup) : null)
                .aliquota(new BigDecimal(aliq))
                .deducao(new BigDecimal(ded))
                .build();
    }

    @Test
    @DisplayName("Helper: SIMPLIFICADO usa DS como total mesmo com deduções legais preenchidas")
    void helperSimplificadoIgnoraDeducoesLegais() {
        IrpfDeclaracaoData data = IrpfDeclaracaoData.builder()
                .tipoTributacao("SIMPLIFICADO")
                .rendimentosTributaveisTotal(new BigDecimal("100000.00"))
                .descontoSimplificado(new BigDecimal("16754.34"))
                .deducaoDependentes(new BigDecimal("2275.08"))
                .despesasMedicas(new BigDecimal("5000.00"))
                .contribuicaoPrevidenciaPrivada(new BigDecimal("3000.00"))
                .build();

        var deducoes = deducoesHelper.montarConformeDeclaracao(data);

        assertEquals(0, new BigDecimal("16754.34").compareTo(deducoes.getTotalDeducoes()));
        assertEquals(0, BigDecimal.ZERO.compareTo(deducoes.getDependentes()));
        assertEquals(0, BigDecimal.ZERO.compareTo(deducoes.getDespesasMedicas()));
    }

    @Test
    @DisplayName("Ailton RFB: ENTREGUE base 24316.09, imposto 110.12, restituir 259.88")
    void ailtonEntregueEspelhaResumoRfb() {
        IrpfDeclaracaoData data = IrpfDeclaracaoData.builder()
                .anoCalendario("2016")
                .exercicio("2017")
                .tipoTributacao("SIMPLIFICADO")
                .rendimentosTributaveisTitularPJ(new BigDecimal("30395.11"))
                .rendimentosTributaveisTotal(new BigDecimal("30395.11"))
                .descontoSimplificado(new BigDecimal("6079.02"))
                // Deduções Completo presentes na extração — NÃO devem entrar no ENTREGUE
                .deducaoDependentes(new BigDecimal("2275.08"))
                .contribuicaoPrevidenciaPrivada(new BigDecimal("138.39"))
                .impostoRetidoFonteTitular(new BigDecimal("370.00"))
                .impostoPagoTotal(new BigDecimal("370.00"))
                .impostoDevido(new BigDecimal("110.12"))
                .impostoRestituir(new BigDecimal("259.88"))
                .saldoImpostoPagar(BigDecimal.ZERO)
                .build();

        var entregue = calculator.calcular(
                data, DestinoAjusteIrpf.DECLARACAO_ENTREGUE, BigDecimal.ZERO, faixas, params);

        assertEquals(0, new BigDecimal("24316.09").compareTo(entregue.baseCalculo()),
                () -> "Base ENTREGUE. obtido=" + entregue.baseCalculo());
        assertEquals(0, new BigDecimal("110.12").compareTo(entregue.impostoDevido()),
                () -> "Imposto devido ENTREGUE. obtido=" + entregue.impostoDevido());
        assertEquals(0, new BigDecimal("259.88").compareTo(entregue.impostoRestituir()),
                () -> "Restituir ENTREGUE. obtido=" + entregue.impostoRestituir());
        assertEquals(0, BigDecimal.ZERO.setScale(2).compareTo(entregue.saldoImpostoPagar().setScale(2)));

        // Não pode cair na base Completo errada (30395.11 − 2275.08)
        assertTrue(entregue.baseCalculo().compareTo(new BigDecimal("28120.03")) != 0);
    }

    @Test
    @DisplayName("SIMULAÇÃO permanece Completo (deduções legais + planilha), distinta do ENTREGUE DS")
    void simulacaoCompletoNaoUsaDescontoSimplificado() {
        IrpfDeclaracaoData data = IrpfDeclaracaoData.builder()
                .anoCalendario("2016")
                .exercicio("2017")
                .tipoTributacao("SIMPLIFICADO")
                .rendimentosTributaveisTitularPJ(new BigDecimal("30395.11"))
                .rendimentosTributaveisTotal(new BigDecimal("30395.11"))
                .descontoSimplificado(new BigDecimal("6079.02"))
                .deducaoDependentes(new BigDecimal("2275.08"))
                .contribuicaoPrevidenciaPrivada(new BigDecimal("138.39"))
                .impostoRetidoFonteTitular(new BigDecimal("370.00"))
                .build();

        BigDecimal prevPlanilha = new BigDecimal("138.39");
        var entregue = calculator.calcular(
                data, DestinoAjusteIrpf.DECLARACAO_ENTREGUE, prevPlanilha, faixas, params);
        var simulacao = calculator.calcular(
                data, DestinoAjusteIrpf.SIMULACAO, prevPlanilha, faixas, params);

        assertEquals(0, new BigDecimal("24316.09").compareTo(entregue.baseCalculo()));
        // Completo: 30395.11 − (2275.08 + 138.39) = 27981.64
        assertEquals(0, new BigDecimal("27981.64").compareTo(simulacao.baseCalculo()),
                () -> "Base SIMULACAO Completo. obtido=" + simulacao.baseCalculo());
        assertTrue(simulacao.baseCalculo().compareTo(entregue.baseCalculo()) != 0);
        assertTrue(simulacao.deducoes().getTotalDeducoes().compareTo(new BigDecimal("6079.02")) != 0);
    }
}

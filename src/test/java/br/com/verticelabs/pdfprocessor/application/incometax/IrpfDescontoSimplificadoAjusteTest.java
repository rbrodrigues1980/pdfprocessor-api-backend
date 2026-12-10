package br.com.verticelabs.pdfprocessor.application.incometax;

import br.com.verticelabs.pdfprocessor.application.tributacao.IrCalculoProgressivoService;
import br.com.verticelabs.pdfprocessor.application.tributacao.IrDoacoesDeducaoCalculator;
import br.com.verticelabs.pdfprocessor.application.tributacao.IrPagamentosDeducaoAggregator;
import br.com.verticelabs.pdfprocessor.application.tributacao.IrSimuladorMotorService;
import br.com.verticelabs.pdfprocessor.domain.model.CampoAjusteIrpf;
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
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DisplayName("Override Desconto Simplificado no ENTREGUE")
class IrpfDescontoSimplificadoAjusteTest {

    private IrpfResultadoPorDestinoCalculator calculator;
    private IrParametrosAnuais params;
    private List<IrTabelaTributacao> faixas;

    @BeforeEach
    void setUp() {
        IrCalculoProgressivoService progressivo = new IrCalculoProgressivoService();
        IrSimuladorMotorService motor = new IrSimuladorMotorService(progressivo, new IrDoacoesDeducaoCalculator());
        ExcelIrpfSimulacaoMapper mapper = new ExcelIrpfSimulacaoMapper(new IrPagamentosDeducaoAggregator());
        ExcelIrpfDeducoesResumoHelper deducoes =
                new ExcelIrpfDeducoesResumoHelper(motor, new IrPagamentosDeducaoAggregator());
        calculator = new IrpfResultadoPorDestinoCalculator(motor, progressivo, mapper, deducoes);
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

    private IrpfDeclaracaoData ailtonBase() {
        return IrpfDeclaracaoData.builder()
                .anoCalendario("2016")
                .exercicio("2017")
                .tipoTributacao("SIMPLIFICADO")
                .rendimentosTributaveisTitularPJ(new BigDecimal("30395.11"))
                .rendimentosTributaveisTotal(new BigDecimal("30395.11"))
                .descontoSimplificado(new BigDecimal("6079.02"))
                .deducaoDependentes(new BigDecimal("2275.08"))
                .impostoRetidoFonteTitular(new BigDecimal("370.00"))
                .build();
    }

    @Test
    @DisplayName("Override DS no ENTREGUE altera base e imposto; Simulação Completo intacta")
    void overrideDsEntregueAlteraBase() {
        IrpfDeclaracaoData data = ailtonBase();
        var semOverride = calculator.calcular(
                data, DestinoAjusteIrpf.DECLARACAO_ENTREGUE, BigDecimal.ZERO, faixas, params);

        Map<CampoAjusteIrpf, BigDecimal> campos = new EnumMap<>(CampoAjusteIrpf.class);
        campos.put(CampoAjusteIrpf.DESCONTO_SIMPLIFICADO, new BigDecimal("8000.00"));
        AjusteManualIrpfResolver.salvarLote(data, DestinoAjusteIrpf.DECLARACAO_ENTREGUE, campos);

        var comOverride = calculator.calcular(
                data, DestinoAjusteIrpf.DECLARACAO_ENTREGUE, BigDecimal.ZERO, faixas, params);
        var simulacao = calculator.calcular(
                data, DestinoAjusteIrpf.SIMULACAO, new BigDecimal("138.39"), faixas, params);

        assertEquals(0, new BigDecimal("24316.09").compareTo(semOverride.baseCalculo()));
        assertEquals(0, new BigDecimal("22395.11").compareTo(comOverride.baseCalculo()),
                () -> "Base com DS 8000. obtido=" + comOverride.baseCalculo());
        assertTrue(comOverride.impostoDevido().compareTo(semOverride.impostoDevido()) != 0);
        assertTrue(simulacao.baseCalculo().compareTo(comOverride.baseCalculo()) != 0);
        assertTrue(simulacao.deducoes().getTotalDeducoes().compareTo(new BigDecimal("8000.00")) != 0);
    }

    @Test
    @DisplayName("aplicar mapeia DESCONTO_SIMPLIFICADO no destino ENTREGUE")
    void aplicarMapeiaDescontoSimplificado() {
        IrpfDeclaracaoData data = ailtonBase();
        Map<CampoAjusteIrpf, BigDecimal> campos = new EnumMap<>(CampoAjusteIrpf.class);
        campos.put(CampoAjusteIrpf.DESCONTO_SIMPLIFICADO, new BigDecimal("9000.00"));
        AjusteManualIrpfResolver.salvarLote(data, DestinoAjusteIrpf.DECLARACAO_ENTREGUE, campos);

        IrpfDeclaracaoData aplicada = AjusteManualIrpfResolver.aplicar(data, DestinoAjusteIrpf.DECLARACAO_ENTREGUE);
        assertEquals(0, new BigDecimal("9000.00").compareTo(aplicada.getDescontoSimplificado()));
        assertEquals(0, new BigDecimal("6079.02").compareTo(
                AjusteManualIrpfResolver.lerOriginal(data, CampoAjusteIrpf.DESCONTO_SIMPLIFICADO)));
    }
}

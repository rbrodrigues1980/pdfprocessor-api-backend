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

@DisplayName("Override de dedução legal no ENTREGUE Simplificado recalcula TOTAL e base")
class IrpfEntregueOverrideDeducaoLegalTest {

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
                .limiteInssDomestico(IrTributacaoParametrosUtil.limiteInssDomestico(2024))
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
                .anoCalendario(2024)
                .tipoIncidencia("ANUAL")
                .faixa(n)
                .limiteInferior(new BigDecimal(inf))
                .limiteSuperior(sup != null ? new BigDecimal(sup) : null)
                .aliquota(new BigDecimal(aliq))
                .deducao(new BigDecimal(ded))
                .build();
    }

    private IrpfDeclaracaoData baseSimplificadoDsZero() {
        return IrpfDeclaracaoData.builder()
                .anoCalendario("2024")
                .exercicio("2025")
                .tipoTributacao("SIMPLIFICADO")
                .rendimentosTributaveisTitularPJ(new BigDecimal("100000.00"))
                .rendimentosTributaveisTotal(new BigDecimal("100000.00"))
                .descontoSimplificado(BigDecimal.ZERO)
                .contribuicaoPrevidenciaPrivada(BigDecimal.ZERO)
                .build();
    }

    @Test
    @DisplayName("Override PREV_COMPLEMENTAR=1000 → TOTAL_DEDUCOES=1000 e base cai 1000")
    void overridePrevMilRecalculaTotalEBase() {
        IrpfDeclaracaoData data = baseSimplificadoDsZero();
        Map<CampoAjusteIrpf, BigDecimal> campos = new EnumMap<>(CampoAjusteIrpf.class);
        campos.put(CampoAjusteIrpf.PREV_COMPLEMENTAR, new BigDecimal("1000.00"));
        AjusteManualIrpfResolver.salvarLote(data, DestinoAjusteIrpf.DECLARACAO_ENTREGUE, campos);

        var calc = calculator.calcular(
                data, DestinoAjusteIrpf.DECLARACAO_ENTREGUE, BigDecimal.ZERO, faixas, params);

        assertEquals(0, new BigDecimal("1000.00").compareTo(calc.deducoes().getPrevComplementarPrivadaEfetiva()));
        assertEquals(0, new BigDecimal("1000.00").compareTo(calc.deducoes().getTotalDeducoes()),
                () -> "TOTAL. obtido=" + calc.deducoes().getTotalDeducoes());
        assertEquals(0, new BigDecimal("99000.00").compareTo(calc.baseCalculo()),
                () -> "Base. obtido=" + calc.baseCalculo());
    }

    @Test
    @DisplayName("Sem override legal → TOTAL = DS (espelho RFB)")
    void semOverrideLegalTotalIgualDs() {
        IrpfDeclaracaoData data = IrpfDeclaracaoData.builder()
                .anoCalendario("2024")
                .exercicio("2025")
                .tipoTributacao("SIMPLIFICADO")
                .rendimentosTributaveisTitularPJ(new BigDecimal("100000.00"))
                .rendimentosTributaveisTotal(new BigDecimal("100000.00"))
                .descontoSimplificado(new BigDecimal("16754.34"))
                .contribuicaoPrevidenciaPrivada(new BigDecimal("3000.00"))
                .despesasMedicas(new BigDecimal("5000.00"))
                .build();

        var calc = calculator.calcular(
                data, DestinoAjusteIrpf.DECLARACAO_ENTREGUE, BigDecimal.ZERO, faixas, params);

        assertEquals(0, new BigDecimal("16754.34").compareTo(calc.deducoes().getTotalDeducoes()));
        assertEquals(0, BigDecimal.ZERO.compareTo(calc.deducoes().getPrevComplementarPrivadaEfetiva()));
        assertEquals(0, new BigDecimal("83245.66").compareTo(calc.baseCalculo()),
                () -> "Base. obtido=" + calc.baseCalculo());
    }

    @Test
    @DisplayName("SIMULAÇÃO: override DESPESAS_MEDICAS altera TOTAL_DEDUCOES")
    void simulacaoOverrideMedicasAlteraTotal() {
        IrpfDeclaracaoData data = IrpfDeclaracaoData.builder()
                .anoCalendario("2024")
                .exercicio("2025")
                .tipoTributacao("COMPLETO")
                .rendimentosTributaveisTitularPJ(new BigDecimal("100000.00"))
                .rendimentosTributaveisTotal(new BigDecimal("100000.00"))
                .despesasMedicas(new BigDecimal("5000.00"))
                .build();

        var sem = calculator.calcular(
                data, DestinoAjusteIrpf.SIMULACAO, BigDecimal.ZERO, faixas, params);

        Map<CampoAjusteIrpf, BigDecimal> campos = new EnumMap<>(CampoAjusteIrpf.class);
        campos.put(CampoAjusteIrpf.DESPESAS_MEDICAS, new BigDecimal("1000.00"));
        AjusteManualIrpfResolver.salvarLote(data, DestinoAjusteIrpf.SIMULACAO, campos);

        var com = calculator.calcular(
                data, DestinoAjusteIrpf.SIMULACAO, BigDecimal.ZERO, faixas, params);

        assertEquals(0, new BigDecimal("5000.00").compareTo(sem.deducoes().getDespesasMedicas()));
        assertEquals(0, new BigDecimal("1000.00").compareTo(com.deducoes().getDespesasMedicas()));
        assertEquals(0, new BigDecimal("1000.00").compareTo(com.deducoes().getTotalDeducoes()));
        assertEquals(0, sem.deducoes().getTotalDeducoes().subtract(new BigDecimal("4000.00"))
                .compareTo(com.deducoes().getTotalDeducoes()));
    }

    @Test
    @DisplayName("SIMULAÇÃO: override PREV_COMPLEMENTAR sem reapicar teto 12%")
    void simulacaoOverridePrevSemTeto() {
        IrpfDeclaracaoData data = IrpfDeclaracaoData.builder()
                .anoCalendario("2024")
                .exercicio("2025")
                .tipoTributacao("COMPLETO")
                .rendimentosTributaveisTitularPJ(new BigDecimal("100000.00"))
                .rendimentosTributaveisTotal(new BigDecimal("100000.00"))
                .build();

        Map<CampoAjusteIrpf, BigDecimal> campos = new EnumMap<>(CampoAjusteIrpf.class);
        campos.put(CampoAjusteIrpf.PREV_COMPLEMENTAR, new BigDecimal("25000.00"));
        AjusteManualIrpfResolver.salvarLote(data, DestinoAjusteIrpf.SIMULACAO, campos);

        var calc = calculator.calcular(
                data, DestinoAjusteIrpf.SIMULACAO, new BigDecimal("20000.00"), faixas, params);

        assertEquals(0, new BigDecimal("25000.00").compareTo(calc.deducoes().getPrevComplementarPrivadaEfetiva()));
        assertEquals(0, new BigDecimal("25000.00").compareTo(calc.deducoes().getTotalDeducoes()));
    }
}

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

@DisplayName("Override PREV_OFICIAL=0 no ENTREGUE remove INSS do TOTAL_DEDUCOES")
class IrpfEntreguePrevOficialZeroTest {

    private static final BigDecimal INSS_FONTES = new BigDecimal("6600.37");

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

    private IrpfDeclaracaoData baseCompletoComInssNasFontes() {
        return IrpfDeclaracaoData.builder()
                .anoCalendario("2024")
                .exercicio("2025")
                .tipoTributacao("COMPLETO")
                .rendimentosTributaveisTitularPJ(new BigDecimal("100000.00"))
                .rendimentosTributaveisTotal(new BigDecimal("100000.00"))
                .contribuicaoPrevidenciaOficialResumo(INSS_FONTES)
                .despesasMedicas(new BigDecimal("500.00"))
                .rendimentosFontesTitular(List.of(
                        IrpfDeclaracaoData.FontePagadoraIrpf.builder()
                                .nome("Empregador")
                                .contrPrevOficial(INSS_FONTES)
                                .build()))
                .build();
    }

    @Test
    @DisplayName("Sem override: TOTAL inclui INSS das fontes")
    void semOverrideTotalIncluiInss() {
        IrpfDeclaracaoData data = baseCompletoComInssNasFontes();
        var calc = calculator.calcular(
                data, DestinoAjusteIrpf.DECLARACAO_ENTREGUE, BigDecimal.ZERO, faixas, params);

        assertEquals(0, INSS_FONTES.compareTo(calc.deducoes().getPrevOficialPublica()));
        // 6600.37 + 500 = 7100.37
        assertEquals(0, new BigDecimal("7100.37").compareTo(calc.deducoes().getTotalDeducoes()));
    }

    @Test
    @DisplayName("Override PREV_OFICIAL=0: linha e TOTAL sem o INSS das fontes")
    void overrideZeroRemoveInssDoTotal() {
        IrpfDeclaracaoData data = baseCompletoComInssNasFontes();
        Map<CampoAjusteIrpf, BigDecimal> campos = new EnumMap<>(CampoAjusteIrpf.class);
        campos.put(CampoAjusteIrpf.PREV_OFICIAL_PUBLICA, BigDecimal.ZERO.setScale(2));
        AjusteManualIrpfResolver.salvarLote(data, DestinoAjusteIrpf.DECLARACAO_ENTREGUE, campos);

        var calc = calculator.calcular(
                data, DestinoAjusteIrpf.DECLARACAO_ENTREGUE, BigDecimal.ZERO, faixas, params);

        assertEquals(0, BigDecimal.ZERO.compareTo(calc.deducoes().getPrevOficialPublica()),
                () -> "PREV. obtido=" + calc.deducoes().getPrevOficialPublica());
        assertEquals(0, new BigDecimal("500.00").compareTo(calc.deducoes().getTotalDeducoes()),
                () -> "TOTAL. obtido=" + calc.deducoes().getTotalDeducoes());
        assertTrue(calc.deducoes().getTotalDeducoes().compareTo(INSS_FONTES) < 0);
    }
}

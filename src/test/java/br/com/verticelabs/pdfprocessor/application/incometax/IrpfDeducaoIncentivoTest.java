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

@DisplayName("Dedução de incentivo: Simplificada e override manual")
class IrpfDeducaoIncentivoTest {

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
                .anoCalendario(2017)
                .tipoIncidencia("ANUAL")
                .faixa(n)
                .limiteInferior(new BigDecimal(inf))
                .limiteSuperior(sup != null ? new BigDecimal(sup) : null)
                .aliquota(new BigDecimal(aliq))
                .deducao(new BigDecimal(ded))
                .build();
    }

    /** Ivone AC 2017 — Simplificada com doação de 600 gravada como incentivo. */
    private IrpfDeclaracaoData ivone2017() {
        return IrpfDeclaracaoData.builder()
                .anoCalendario("2017")
                .exercicio("2018")
                .tipoTributacao("SIMPLIFICADO")
                .rendimentosTributaveisTitularPJ(new BigDecimal("156787.87"))
                .rendimentosTributaveisTotal(new BigDecimal("156787.87"))
                .descontoSimplificado(new BigDecimal("16754.34"))
                .deducaoIncentivo(new BigDecimal("600.00"))
                .impostoSobreRRA(new BigDecimal("8296.31"))
                .impostoRetidoFonteTitular(new BigDecimal("18620.10"))
                .impostoRetidoRRA(new BigDecimal("6748.03"))
                .build();
    }

    private IrpfDeclaracaoData completoComDoacao() {
        return IrpfDeclaracaoData.builder()
                .anoCalendario("2017")
                .exercicio("2018")
                .tipoTributacao("COMPLETO")
                .rendimentosTributaveisTitularPJ(new BigDecimal("100000.00"))
                .rendimentosTributaveisTotal(new BigDecimal("100000.00"))
                .despesasMedicas(new BigDecimal("1000.00"))
                .deducaoIncentivo(new BigDecimal("600.00"))
                .impostoRetidoFonteTitular(new BigDecimal("10000.00"))
                .build();
    }

    private static void assertValor(String esperado, BigDecimal obtido, String campo) {
        assertEquals(0, new BigDecimal(esperado).compareTo(obtido), () -> campo + " obtido=" + obtido);
    }

    @Test
    @DisplayName("Ivone 2017 Simplificada: sem incentivo, saldo 11.005,08")
    void simplificadaNaoDeduzIncentivo() {
        var calc = calculator.calcular(
                ivone2017(), DestinoAjusteIrpf.DECLARACAO_ENTREGUE, BigDecimal.ZERO, faixas, params);

        assertValor("140033.53", calc.baseCalculo(), "base");
        assertValor("28076.90", calc.impostoDevido(), "imposto devido");
        assertValor("0", calc.deducaoIncentivo(), "incentivo");
        assertValor("28076.90", calc.impostoDevidoI(), "imposto devido I");
        assertValor("36373.21", calc.totalImpostoDevido(), "total devido");
        assertValor("25368.13", calc.totalImpostoPago(), "total pago");
        assertValor("11005.08", calc.saldoImpostoPagar(), "saldo");
    }

    @Test
    @DisplayName("Simplificada com override de dedução legal continua sem incentivo")
    void simplificadaForcadaNasDeducoesLegaisSemIncentivo() {
        IrpfDeclaracaoData data = ivone2017();
        Map<CampoAjusteIrpf, BigDecimal> campos = new EnumMap<>(CampoAjusteIrpf.class);
        campos.put(CampoAjusteIrpf.DESPESAS_MEDICAS, new BigDecimal("1000.00"));
        AjusteManualIrpfResolver.salvarLote(data, DestinoAjusteIrpf.DECLARACAO_ENTREGUE, campos);

        var calc = calculator.calcular(
                data, DestinoAjusteIrpf.DECLARACAO_ENTREGUE, BigDecimal.ZERO, faixas, params);

        assertValor("0", calc.deducaoIncentivo(), "incentivo");
        assertEquals(0, calc.impostoDevido().compareTo(calc.impostoDevidoI()));
    }

    @Test
    @DisplayName("Completo: override 0 e 300 de incentivo substituem o calculado")
    void overrideIncentivoNoCompleto() {
        var sem = calculator.calcular(
                completoComDoacao(), DestinoAjusteIrpf.DECLARACAO_ENTREGUE, BigDecimal.ZERO, faixas, params);
        assertValor("600.00", sem.deducaoIncentivo(), "incentivo sem override");

        IrpfDeclaracaoData zero = completoComDoacao();
        salvarIncentivo(zero, BigDecimal.ZERO.setScale(2));
        var comZero = calculator.calcular(
                zero, DestinoAjusteIrpf.DECLARACAO_ENTREGUE, BigDecimal.ZERO, faixas, params);
        assertValor("0", comZero.deducaoIncentivo(), "incentivo override 0");
        assertEquals(0, comZero.impostoDevido().compareTo(comZero.impostoDevidoI()));
        assertValor(sem.saldoImpostoPagar().add(new BigDecimal("600.00")).toPlainString(),
                comZero.saldoImpostoPagar(), "saldo override 0");

        IrpfDeclaracaoData trezentos = completoComDoacao();
        salvarIncentivo(trezentos, new BigDecimal("300.00"));
        var com300 = calculator.calcular(
                trezentos, DestinoAjusteIrpf.DECLARACAO_ENTREGUE, BigDecimal.ZERO, faixas, params);
        assertValor("300.00", com300.deducaoIncentivo(), "incentivo override 300");
        assertValor(com300.impostoDevido().subtract(new BigDecimal("300.00")).toPlainString(),
                com300.impostoDevidoI(), "imposto devido I override 300");
    }

    private static void salvarIncentivo(IrpfDeclaracaoData data, BigDecimal valor) {
        Map<CampoAjusteIrpf, BigDecimal> campos = new EnumMap<>(CampoAjusteIrpf.class);
        campos.put(CampoAjusteIrpf.DEDUCAO_INCENTIVO, valor);
        AjusteManualIrpfResolver.salvarLote(data, DestinoAjusteIrpf.DECLARACAO_ENTREGUE, campos);
    }
}

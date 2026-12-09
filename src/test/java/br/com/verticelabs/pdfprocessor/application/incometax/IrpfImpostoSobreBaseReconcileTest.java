package br.com.verticelabs.pdfprocessor.application.incometax;

import br.com.verticelabs.pdfprocessor.application.tributacao.IrCalculoProgressivoService;
import br.com.verticelabs.pdfprocessor.application.tributacao.IrDoacoesDeducaoCalculator;
import br.com.verticelabs.pdfprocessor.application.tributacao.IrSimuladorMotorService;
import br.com.verticelabs.pdfprocessor.application.tributacao.dto.ModeloTributacaoResultDTO;
import br.com.verticelabs.pdfprocessor.application.tributacao.dto.SimuladorIrpfRequest;
import br.com.verticelabs.pdfprocessor.domain.model.CampoAjusteIrpf;
import br.com.verticelabs.pdfprocessor.domain.model.DestinoAjusteIrpf;
import br.com.verticelabs.pdfprocessor.domain.model.IrParametrosAnuais;
import br.com.verticelabs.pdfprocessor.domain.model.IrTabelaTributacao;
import br.com.verticelabs.pdfprocessor.domain.model.IrpfDeclaracaoData;
import br.com.verticelabs.pdfprocessor.infrastructure.config.IrTributacaoParametrosUtil;
import br.com.verticelabs.pdfprocessor.infrastructure.excel.ExcelIrpfDeducoesResumoHelper;
import br.com.verticelabs.pdfprocessor.infrastructure.excel.ExcelIrpfSimulacaoMapper;
import br.com.verticelabs.pdfprocessor.application.tributacao.IrPagamentosDeducaoAggregator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DisplayName("Reconcile imposto sobre base exibida")
class IrpfImpostoSobreBaseReconcileTest {

    private IrpfResultadoPorDestinoCalculator calculator;
    private IrCalculoProgressivoService progressivo;
    private IrParametrosAnuais params;
    private List<IrTabelaTributacao> faixas;

    @BeforeEach
    void setUp() {
        progressivo = new IrCalculoProgressivoService();
        IrSimuladorMotorService motor = new IrSimuladorMotorService(progressivo, new IrDoacoesDeducaoCalculator());
        ExcelIrpfSimulacaoMapper mapper = new ExcelIrpfSimulacaoMapper(new IrPagamentosDeducaoAggregator());
        ExcelIrpfDeducoesResumoHelper deducoes = new ExcelIrpfDeducoesResumoHelper(
                motor, new IrPagamentosDeducaoAggregator());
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

    private static IrTabelaTributacao faixa(
            int n, String inf, String sup, String aliq, String ded) {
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
    @DisplayName("Base divergente do motor força novo Imposto devido na tabela")
    void baseDivergenteRecalculaImposto() {
        BigDecimal baseExibida = new BigDecimal("449485.10");
        BigDecimal baseMotor = new BigDecimal("450376.51");
        // Valor propositalmente “grudado” (não corresponde à base exibida).
        BigDecimal impostoGrudado = new BigDecimal("99999.99");

        ModeloTributacaoResultDTO modelo = ModeloTributacaoResultDTO.builder()
                .baseCalculo(baseMotor)
                .impostoDevidoAposReducao(impostoGrudado)
                .impostoDevidoFinal(impostoGrudado)
                .deducoesEspeciais(BigDecimal.ZERO)
                .creditoInssDomestico(BigDecimal.ZERO)
                .aliquotaEfetiva(new BigDecimal("25.00"))
                .build();

        SimuladorIrpfRequest req = SimuladorIrpfRequest.builder()
                .anoCalendario(2016)
                .build();

        var reconciliado = calculator.reconciliarImpostoSobreBase(
                baseExibida, modelo, req, faixas, params);

        BigDecimal esperado = progressivo.calcular(
                faixas, baseExibida, BigDecimal.ZERO, BigDecimal.ZERO, params).getImpostoDevido();
        BigDecimal impostoNaBaseMotor = progressivo.calcular(
                faixas, baseMotor, BigDecimal.ZERO, BigDecimal.ZERO, params).getImpostoDevido();

        assertEquals(0, esperado.compareTo(reconciliado.impostoDevido()),
                () -> "Esperado " + esperado + " obtido " + reconciliado.impostoDevido());
        assertTrue(reconciliado.impostoDevido().compareTo(impostoGrudado) != 0,
                "Imposto reconciliado não deve permanecer grudado no valor do motor");
        assertTrue(esperado.compareTo(impostoNaBaseMotor) != 0,
                "Bases distintas devem gerar impostos distintos neste fixture");
    }

    @Test
    @DisplayName("Base igual à do motor mantém imposto do modelo")
    void baseIgualMantemModelo() {
        BigDecimal base = new BigDecimal("450376.51");
        BigDecimal imposto = new BigDecimal("113176.08");

        ModeloTributacaoResultDTO modelo = ModeloTributacaoResultDTO.builder()
                .baseCalculo(base)
                .impostoDevidoAposReducao(imposto)
                .impostoDevidoFinal(imposto)
                .deducoesEspeciais(BigDecimal.ZERO)
                .creditoInssDomestico(BigDecimal.ZERO)
                .aliquotaEfetiva(new BigDecimal("25.13"))
                .build();

        var reconciliado = calculator.reconciliarImpostoSobreBase(
                base, modelo, SimuladorIrpfRequest.builder().anoCalendario(2016).build(), faixas, params);

        assertEquals(0, imposto.compareTo(reconciliado.impostoDevido()));
        assertEquals(0, new BigDecimal("25.13").compareTo(reconciliado.aliquotaEfetiva()));
    }

    @Test
    @DisplayName("Override de dedução na simulação altera Imposto devido no calculator")
    void overrideDeducaoAlteraImpostoCalculator() {
        IrpfDeclaracaoData data = IrpfDeclaracaoData.builder()
                .anoCalendario("2016")
                .exercicio("2017")
                .tipoTributacao("COMPLETO")
                .rendimentosTributaveisTitularPJ(new BigDecimal("500000.00"))
                .rendimentosTributaveisTotal(new BigDecimal("500000.00"))
                .contribuicaoPrevidenciaPrivada(new BigDecimal("10000.00"))
                .despesasMedicas(new BigDecimal("20000.00"))
                .impostoRetidoFonteTitular(new BigDecimal("80000.00"))
                .impostoPagoTotal(new BigDecimal("80000.00"))
                .impostoDevido(new BigDecimal("113176.08"))
                .build();

        var semOverride = calculator.calcular(
                data, DestinoAjusteIrpf.SIMULACAO, new BigDecimal("60000.00"), faixas, params);

        Map<CampoAjusteIrpf, BigDecimal> campos = new EnumMap<>(CampoAjusteIrpf.class);
        campos.put(CampoAjusteIrpf.DESPESAS_MEDICAS, new BigDecimal("80000.00"));
        AjusteManualIrpfResolver.salvarLote(data, DestinoAjusteIrpf.SIMULACAO, campos);

        var comOverride = calculator.calcular(
                data, DestinoAjusteIrpf.SIMULACAO, new BigDecimal("60000.00"), faixas, params);

        assertTrue(comOverride.baseCalculo().compareTo(semOverride.baseCalculo()) < 0,
                () -> "Base com mais dedução deveria cair. sem="
                        + semOverride.baseCalculo() + " com=" + comOverride.baseCalculo());
        assertTrue(comOverride.impostoDevido().compareTo(semOverride.impostoDevido()) != 0,
                () -> "Imposto devido deveria acompanhar a base. sem="
                        + semOverride.impostoDevido() + " com=" + comOverride.impostoDevido());
    }
}

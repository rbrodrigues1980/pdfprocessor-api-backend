package br.com.verticelabs.pdfprocessor.application.incometax;

import br.com.verticelabs.pdfprocessor.application.tributacao.IrCalculoProgressivoService;
import br.com.verticelabs.pdfprocessor.application.tributacao.IrDoacoesDeducaoCalculator;
import br.com.verticelabs.pdfprocessor.application.tributacao.IrPagamentosDeducaoAggregator;
import br.com.verticelabs.pdfprocessor.application.tributacao.IrSimuladorMotorService;
import br.com.verticelabs.pdfprocessor.application.tributacao.dto.SimuladorIrpfRequest;
import br.com.verticelabs.pdfprocessor.domain.model.CampoAjusteIrpf;
import br.com.verticelabs.pdfprocessor.domain.model.DestinoAjusteIrpf;
import br.com.verticelabs.pdfprocessor.domain.model.IrpfDeclaracaoData;
import br.com.verticelabs.pdfprocessor.infrastructure.excel.ExcelIrpfDeducoesResumoDTO;
import br.com.verticelabs.pdfprocessor.infrastructure.excel.ExcelIrpfDeducoesResumoHelper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.EnumMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Exigibilidade suspensa (Simulação) eleva o total e libera o teto de 12% do PGBL da planilha.
 */
class IrpfExigSuspensaDepositoTest {

    private ExcelIrpfDeducoesResumoHelper deducoesHelper;

    @BeforeEach
    void setUp() {
        IrSimuladorMotorService motor = new IrSimuladorMotorService(
                new IrCalculoProgressivoService(), new IrDoacoesDeducaoCalculator());
        deducoesHelper = new ExcelIrpfDeducoesResumoHelper(motor, new IrPagamentosDeducaoAggregator());
    }

    @Test
    @DisplayName("Sem override PREV: teto 12% sobe com exig. suspensa e prev. efetiva acompanha")
    void teto12SobeComExigSuspensa() {
        // Total base 100_000 → teto 12_000; planilha bruta 20_000 fica truncada em 12_000.
        // +15_000 exig. → total 115_000 → teto 13_800 → efetiva sobe para 13_800.
        IrpfDeclaracaoData data = IrpfDeclaracaoData.builder()
                .rendimentosTributaveisTitularPJ(new BigDecimal("100000.00"))
                .rendimentosTributaveisTotal(new BigDecimal("100000.00"))
                .build();

        BigDecimal planilhaBruta = new BigDecimal("20000.00");

        IrpfDeclaracaoData base = AjusteManualIrpfResolver.aplicar(data, DestinoAjusteIrpf.SIMULACAO);
        SimuladorIrpfRequest reqBase = new SimuladorIrpfRequest();
        reqBase.setPrevidenciaPrivada(planilhaBruta);
        ExcelIrpfDeducoesResumoDTO dedBase = deducoesHelper.montar(base, reqBase, planilhaBruta, null);
        assertEquals(new BigDecimal("12000.00"), dedBase.getLimite12PctRendimentos());
        assertEquals(new BigDecimal("12000.00"), dedBase.getPrevComplementarPrivadaEfetiva());

        Map<CampoAjusteIrpf, BigDecimal> campos = new EnumMap<>(CampoAjusteIrpf.class);
        campos.put(CampoAjusteIrpf.RENDIMENTOS_EXIG_SUSPENSA_DEPOSITO, new BigDecimal("15000.00"));
        AjusteManualIrpfResolver.salvarLote(data, DestinoAjusteIrpf.SIMULACAO, campos);

        IrpfDeclaracaoData comExig = AjusteManualIrpfResolver.aplicar(data, DestinoAjusteIrpf.SIMULACAO);
        assertEquals(new BigDecimal("115000.00"), comExig.getRendimentosTributaveisTotal());

        SimuladorIrpfRequest req = new SimuladorIrpfRequest();
        req.setPrevidenciaPrivada(planilhaBruta);
        ExcelIrpfDeducoesResumoDTO ded = deducoesHelper.montar(comExig, req, planilhaBruta, null);

        assertEquals(new BigDecimal("13800.00"), ded.getLimite12PctRendimentos());
        assertEquals(new BigDecimal("13800.00"), ded.getPrevComplementarPrivadaEfetiva());
        assertEquals(planilhaBruta, ded.getPrevComplementarPlanilhaBruta());
    }

    @Test
    @DisplayName("Com override PREV_COMPLEMENTAR: valor informado sem reapicar teto")
    void overridePrevSemTeto() {
        IrpfDeclaracaoData data = IrpfDeclaracaoData.builder()
                .rendimentosTributaveisTitularPJ(new BigDecimal("100000.00"))
                .rendimentosTributaveisTotal(new BigDecimal("100000.00"))
                .build();

        Map<CampoAjusteIrpf, BigDecimal> campos = new EnumMap<>(CampoAjusteIrpf.class);
        campos.put(CampoAjusteIrpf.RENDIMENTOS_EXIG_SUSPENSA_DEPOSITO, new BigDecimal("15000.00"));
        campos.put(CampoAjusteIrpf.PREV_COMPLEMENTAR, new BigDecimal("25000.00"));
        AjusteManualIrpfResolver.salvarLote(data, DestinoAjusteIrpf.SIMULACAO, campos);

        IrpfDeclaracaoData aplicada = AjusteManualIrpfResolver.aplicar(data, DestinoAjusteIrpf.SIMULACAO);
        SimuladorIrpfRequest req = new SimuladorIrpfRequest();
        ExcelIrpfDeducoesResumoDTO ded = deducoesHelper.montar(aplicada, req, new BigDecimal("20000.00"), null);

        assertEquals(new BigDecimal("25000.00"), ded.getPrevComplementarPrivadaEfetiva());
    }
}

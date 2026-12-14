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
    @DisplayName("Sandra 2020: 12% sobe ao incluir exig. suspensa ou ao aumentar o rendimento de PJ")
    void sandra2020TetoAcompanhaRendimento() {
        BigDecimal pj = new BigDecimal("183927.07");
        BigDecimal exig = new BigDecimal("35881.53");
        BigDecimal planilhaBruta = new BigDecimal("40000.00");

        IrpfDeclaracaoData data = IrpfDeclaracaoData.builder()
                .rendimentosTributaveisTitularPJ(pj)
                .rendimentosTributaveisTotal(pj)
                .build();

        IrpfDeclaracaoData base = AjusteManualIrpfResolver.aplicar(data, DestinoAjusteIrpf.SIMULACAO);
        SimuladorIrpfRequest reqBase = new SimuladorIrpfRequest();
        reqBase.setPrevidenciaPrivada(planilhaBruta);
        ExcelIrpfDeducoesResumoDTO semAcrescimo = deducoesHelper.montar(base, reqBase, planilhaBruta, null);
        assertEquals(new BigDecimal("22071.25"), semAcrescimo.getPrevComplementarPrivadaEfetiva());

        Map<CampoAjusteIrpf, BigDecimal> exigSuspensa = new EnumMap<>(CampoAjusteIrpf.class);
        exigSuspensa.put(CampoAjusteIrpf.RENDIMENTOS_EXIG_SUSPENSA_DEPOSITO, exig);
        AjusteManualIrpfResolver.salvarLote(data, DestinoAjusteIrpf.SIMULACAO, exigSuspensa);
        IrpfDeclaracaoData comExig = AjusteManualIrpfResolver.aplicar(data, DestinoAjusteIrpf.SIMULACAO);
        assertEquals(new BigDecimal("219808.60"), comExig.getRendimentosTributaveisTotal());

        SimuladorIrpfRequest reqExig = new SimuladorIrpfRequest();
        reqExig.setPrevidenciaPrivada(planilhaBruta);
        ExcelIrpfDeducoesResumoDTO comTetoNovo = deducoesHelper.montar(comExig, reqExig, planilhaBruta, null);
        assertEquals(new BigDecimal("26377.03"), comTetoNovo.getLimite12PctRendimentos());
        assertEquals(new BigDecimal("26377.03"), comTetoNovo.getPrevComplementarPrivadaEfetiva());

        IrpfDeclaracaoData soPj = IrpfDeclaracaoData.builder()
                .rendimentosTributaveisTitularPJ(pj)
                .rendimentosTributaveisTotal(pj)
                .build();
        Map<CampoAjusteIrpf, BigDecimal> pjMaior = new EnumMap<>(CampoAjusteIrpf.class);
        pjMaior.put(CampoAjusteIrpf.RENDIMENTOS_PJ_TITULAR, pj.add(exig));
        AjusteManualIrpfResolver.salvarLote(soPj, DestinoAjusteIrpf.SIMULACAO, pjMaior);
        IrpfDeclaracaoData comPj = AjusteManualIrpfResolver.aplicar(soPj, DestinoAjusteIrpf.SIMULACAO);
        SimuladorIrpfRequest reqPj = new SimuladorIrpfRequest();
        reqPj.setPrevidenciaPrivada(planilhaBruta);
        ExcelIrpfDeducoesResumoDTO prevPj = deducoesHelper.montar(comPj, reqPj, planilhaBruta, null);
        assertEquals(new BigDecimal("26377.03"), prevPj.getPrevComplementarPrivadaEfetiva());
    }

    @Test
    @DisplayName("Sandra 2020 regressão: sem exig. 22071,25; com exig. 26377,03")
    void sandra2020RegressaoPrev12() {
        BigDecimal pj = new BigDecimal("183927.07");
        BigDecimal exig = new BigDecimal("35881.53");
        BigDecimal planilhaBruta = new BigDecimal("40000.00");

        IrpfDeclaracaoData data = IrpfDeclaracaoData.builder()
                .rendimentosTributaveisTitularPJ(pj)
                .rendimentosTributaveisTotal(pj)
                .contribuicaoPrevidenciaOficialRra(new BigDecimal("10.00"))
                .livroCaixa(new BigDecimal("5.00"))
                .pensaoAlimenticiaJudicialRra(new BigDecimal("1.00"))
                .build();

        IrpfDeclaracaoData base = AjusteManualIrpfResolver.aplicar(data, DestinoAjusteIrpf.SIMULACAO);
        SimuladorIrpfRequest reqBase = new SimuladorIrpfRequest();
        reqBase.setPrevidenciaPrivada(planilhaBruta);
        ExcelIrpfDeducoesResumoDTO sem = deducoesHelper.montar(base, reqBase, planilhaBruta, null);
        assertEquals(new BigDecimal("22071.25"), sem.getPrevComplementarPrivadaEfetiva());
        assertEquals(new BigDecimal("10.00"), sem.getPrevOficialRra());
        assertEquals(new BigDecimal("5.00"), sem.getLivroCaixa());
        assertEquals(new BigDecimal("1.00"), sem.getPensaoJudicialRra());

        Map<CampoAjusteIrpf, BigDecimal> campos = new EnumMap<>(CampoAjusteIrpf.class);
        campos.put(CampoAjusteIrpf.RENDIMENTOS_EXIG_SUSPENSA_DEPOSITO, exig);
        AjusteManualIrpfResolver.salvarLote(data, DestinoAjusteIrpf.SIMULACAO, campos);
        IrpfDeclaracaoData comExig = AjusteManualIrpfResolver.aplicar(data, DestinoAjusteIrpf.SIMULACAO);
        SimuladorIrpfRequest req = new SimuladorIrpfRequest();
        req.setPrevidenciaPrivada(planilhaBruta);
        ExcelIrpfDeducoesResumoDTO com = deducoesHelper.montar(comExig, req, planilhaBruta, null);
        assertEquals(new BigDecimal("26377.03"), com.getPrevComplementarPrivadaEfetiva());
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

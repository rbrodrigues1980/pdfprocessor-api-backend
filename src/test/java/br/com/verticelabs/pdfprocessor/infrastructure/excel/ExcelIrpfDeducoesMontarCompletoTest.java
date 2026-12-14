package br.com.verticelabs.pdfprocessor.infrastructure.excel;

import br.com.verticelabs.pdfprocessor.application.tributacao.IrCalculoProgressivoService;
import br.com.verticelabs.pdfprocessor.application.tributacao.IrDoacoesDeducaoCalculator;
import br.com.verticelabs.pdfprocessor.application.tributacao.IrPagamentosDeducaoAggregator;
import br.com.verticelabs.pdfprocessor.application.tributacao.IrSimuladorMotorService;
import br.com.verticelabs.pdfprocessor.application.tributacao.dto.SimuladorIrpfRequest;
import br.com.verticelabs.pdfprocessor.domain.model.IrpfDeclaracaoData;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Simulação ({@code montar}) deve espelhar prev. RRA, livro caixa e pensão RRA no total.
 */
class ExcelIrpfDeducoesMontarCompletoTest {

    private ExcelIrpfDeducoesResumoHelper helper;

    @BeforeEach
    void setUp() {
        IrSimuladorMotorService motor = new IrSimuladorMotorService(
                new IrCalculoProgressivoService(), new IrDoacoesDeducaoCalculator());
        helper = new ExcelIrpfDeducoesResumoHelper(motor, new IrPagamentosDeducaoAggregator());
    }

    @Test
    @DisplayName("Prev RRA, livro e pensão RRA entram nas linhas e no TOTAL_DEDUCOES")
    void incluiPrevRraLivroPensaoRraNoTotal() {
        IrpfDeclaracaoData data = IrpfDeclaracaoData.builder()
                .rendimentosTributaveisTitularPJ(new BigDecimal("100000.00"))
                .rendimentosTributaveisTotal(new BigDecimal("100000.00"))
                .contribuicaoPrevidenciaOficialRra(new BigDecimal("100.00"))
                .pensaoAlimenticiaJudicialRra(new BigDecimal("200.00"))
                .livroCaixa(new BigDecimal("300.00"))
                .despesasMedicas(new BigDecimal("50.00"))
                .build();

        SimuladorIrpfRequest req = new SimuladorIrpfRequest();
        ExcelIrpfDeducoesResumoDTO ded = helper.montar(data, req, BigDecimal.ZERO, null);

        assertEquals(new BigDecimal("100.00"), ded.getPrevOficialRra());
        assertEquals(new BigDecimal("200.00"), ded.getPensaoJudicialRra());
        assertEquals(new BigDecimal("300.00"), ded.getLivroCaixa());
        assertEquals(new BigDecimal("50.00"), ded.getDespesasMedicas());
        // 100 + 200 + 300 + 50 = 650 (sem prev. complementar / demais zerados)
        assertEquals(new BigDecimal("650.00"), ded.getTotalDeducoes());
    }

    @Test
    @DisplayName("Override de prev. RRA na simulação prevalece sobre o PDF")
    void overridePrevRraPrevalece() {
        IrpfDeclaracaoData data = IrpfDeclaracaoData.builder()
                .rendimentosTributaveisTotal(new BigDecimal("100000.00"))
                .contribuicaoPrevidenciaOficialRra(new BigDecimal("100.00"))
                .ajusteSimulacaoPrevOficialRra(new BigDecimal("555.00"))
                .build();

        ExcelIrpfDeducoesResumoDTO ded = helper.montar(data, new SimuladorIrpfRequest(), BigDecimal.ZERO, null);
        assertEquals(new BigDecimal("555.00"), ded.getPrevOficialRra());
    }
}

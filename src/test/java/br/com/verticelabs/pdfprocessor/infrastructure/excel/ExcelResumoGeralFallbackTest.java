package br.com.verticelabs.pdfprocessor.infrastructure.excel;

import br.com.verticelabs.pdfprocessor.domain.model.IrpfDeclaracaoData;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ExcelResumoGeralFallbackTest {

    @Test
    void tabelaAusenteMarcaFallbackENaoMudaOPrincipal() {
        ExcelResumoGeralHelper helper = ExcelResumoGeralTestSupport.novoResumoHelper();
        IrpfDeclaracaoData data = IrpfDeclaracaoData.builder()
                .impostoRestituir(new BigDecimal("100.00"))
                .saldoImpostoPagar(BigDecimal.ZERO)
                .build();

        ExcelResumoGeralLinhaDTO linha = helper.montarLinha("2018", data, BigDecimal.ZERO, List.of(), null, null);

        assertTrue(linha.isFallbackPdf());
        assertEquals(0, linha.getPrincipal().compareTo(BigDecimal.ZERO.setScale(2)));
        assertEquals(0, linha.getValorDeclaracao().compareTo(new BigDecimal("100.00")));
        assertEquals(0, linha.getValorSimulacao().compareTo(new BigDecimal("100.00")));
    }
}

package br.com.verticelabs.pdfprocessor.infrastructure.excel;

import br.com.verticelabs.pdfprocessor.domain.model.InformeRendimentosData;
import br.com.verticelabs.pdfprocessor.domain.model.IrpfDeclaracaoData;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class IrJudicialQuadroRendimentosTest {

    private static IrpfDeclaracaoData declaracao(String ano, IrpfDeclaracaoData.FontePagadoraIrpf... fontes) {
        return IrpfDeclaracaoData.builder()
                .anoCalendario(ano)
                .rendimentosFontesTitular(List.of(fontes))
                .build();
    }

    private static IrpfDeclaracaoData.FontePagadoraIrpf fonte(String nome, String cnpj, String valor) {
        return IrpfDeclaracaoData.FontePagadoraIrpf.builder()
                .nome(nome).cnpjCpf(cnpj).rendRecebidosPJ(new BigDecimal(valor)).build();
    }

    private static InformeRendimentosData informe(String ano, String valor) {
        return InformeRendimentosData.builder()
                .anoCalendario(ano).rendimentosTributaveis(new BigDecimal(valor)).build();
    }

    private static Map<String, IrpfDeclaracaoData> declaracoes() {
        return Map.of(
                "2016", declaracao("2016",
                        fonte("CAIXA ECONOMICA FEDERAL", "00.360.305/0001-04", "239558.62"),
                        fonte("OUTRA EMPRESA", "11.111.111/0001-11", "5000.00")),
                "2019", declaracao("2019",
                        fonte("FUNCEF - FUNDACAO DOS ECONOMIARIOS FEDERAIS", "00.436.923/0001-90", "96622.00")),
                "2018", declaracao("2018",
                        fonte("FUNCEF", null, "1000.00")));
    }

    private static Map<String, InformeRendimentosData> informes() {
        return Map.of(
                "2016", informe("2016", "239558.62"),
                "2019", informe("2019", "119981.55"));
    }

    @Test
    void comparaDeclaracaoComInformeSoCaixaEFuncef() {
        var linhas = IrJudicialExcelHelper.montarQuadroRendimentos(declaracoes(), informes());

        assertEquals(3, linhas.size());
        var l2016 = linhas.get(0);
        assertEquals("2017/2016", l2016.rotulo());
        assertEquals(0, new BigDecimal("239558.62").compareTo(l2016.declaracao()));
        assertEquals(0, BigDecimal.ZERO.compareTo(l2016.valorAMenor()));

        var l2018 = linhas.get(1);
        assertEquals("2019/2018", l2018.rotulo());
        assertEquals(0, new BigDecimal("1000.00").compareTo(l2018.declaracao()));
        assertNull(l2018.informe());
        assertNull(l2018.valorAMenor());

        var l2019 = linhas.get(2);
        assertEquals("2020/2019", l2019.rotulo());
        assertEquals(0, new BigDecimal("96622.00").compareTo(l2019.declaracao()));
        assertEquals(0, new BigDecimal("119981.55").compareTo(l2019.informe()));
        assertEquals(0, new BigDecimal("23359.55").compareTo(l2019.valorAMenor()));
    }

    @Test
    void desenhaQuadroAbaixoDaPosicaoInformada() throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook()) {
            Sheet sheet = wb.createSheet(IrJudicialExcelHelper.NOME_ABA);
            int fim = IrJudicialExcelHelper.preencherQuadroRendimentos(sheet, 5, declaracoes(), informes());

            Row header = sheet.getRow(5);
            assertEquals("Ano/Exercício", header.getCell(0).getStringCellValue());
            assertEquals("Valor a Menor Lançado nas Declarações de IR", header.getCell(3).getStringCellValue());
            assertEquals("Cenários", header.getCell(4).getStringCellValue());

            Row ultima = sheet.getRow(8);
            assertEquals("2020/2019", ultima.getCell(0).getStringCellValue());
            assertEquals(23359.55, ultima.getCell(3).getNumericCellValue(), 0.001);
            assertEquals(9, fim);
        }
    }
}

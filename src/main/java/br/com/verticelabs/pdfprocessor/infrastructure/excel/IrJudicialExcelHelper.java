package br.com.verticelabs.pdfprocessor.infrastructure.excel;

import br.com.verticelabs.pdfprocessor.domain.model.InformeRendimentosData;
import br.com.verticelabs.pdfprocessor.domain.model.IrpfDeclaracaoData;
import br.com.verticelabs.pdfprocessor.interfaces.consolidation.dto.ConsolidationRow;
import br.com.verticelabs.pdfprocessor.infrastructure.pdf.RubricaValidator;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.BorderStyle;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.HorizontalAlignment;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.VerticalAlignment;
import org.apache.poi.ss.usermodel.Workbook;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * Aba Excel "IR Judicial": 4326/4327/4426 com a descrição do contracheque.
 * Essas linhas não entram nas abas de ano nem na Consolidação.
 * Soma simples dos 12 meses — sem regra Funcef de 13º/FEV+NOV.
 */
@Slf4j
public final class IrJudicialExcelHelper {

    public static final String NOME_ABA = "IR Judicial";
    public static final String CODIGO_4326 = "4326";
    public static final String CODIGO_4327 = "4327";
    public static final String CODIGO_4426 = "4426";
    public static final String DESCRICAO_4326 = "IMPOSTO RENDA ACAO JUDICIAL";
    public static final String DESCRICAO_4327 = "IMPOSTO DE RENDA - DEP JUDICIAL";
    public static final String DESCRICAO_4426 = "IR AB. AN. FUNCEF AC. JUDIC";

    public static final List<Linha> LINHAS = List.of(
            new Linha(CODIGO_4326, DESCRICAO_4326),
            new Linha(CODIGO_4327, DESCRICAO_4327),
            new Linha(CODIGO_4426, DESCRICAO_4426));

    private static final RoundingMode RM = RoundingMode.HALF_UP;

    private IrJudicialExcelHelper() {
    }

    public record Linha(String codigo, String descricaoPadrao) {
    }

    /** Código + descrição do contracheque: só estas linhas vão para a aba IR Judicial. */
    public static boolean ehLinhaJudicial(ConsolidationRow row) {
        if (row == null) {
            return false;
        }
        return ehLinhaJudicial(row.getCodigo(), row.getDescricao());
    }

    public static boolean ehLinhaJudicial(String codigo, String descricao) {
        return linhaDaRubrica(codigo, descricao) != null;
    }

    /**
     * Critério único (usado em abas de ano, Consolidação e aba IR Judicial):
     * <ul>
     *   <li>4327: sempre judicial pelo código;</li>
     *   <li>4326: descrição padrão ou contendo JUDIC;</li>
     *   <li>4426: descrição padrão ou contendo JUDIC e FUNCEF.</li>
     * </ul>
     * Homônimas (ex.: 4326 "IMPOSTO DE RENDA - GRAT NATAL") continuam fora.
     */
    static boolean bateLinha(Linha linha, String codigo, String descricao) {
        if (linha == null || codigo == null || !linha.codigo().equals(codigo.trim())) {
            return false;
        }
        if (CODIGO_4327.equals(linha.codigo())) {
            return true;
        }
        if (descricaoBate(descricao, linha.descricaoPadrao())) {
            return true;
        }
        String n = normalizeDescricao(descricao);
        if (!n.contains("JUDIC")) {
            return false;
        }
        return !CODIGO_4426.equals(linha.codigo()) || n.contains("FUNCEF");
    }

    /** Linha fixa da aba que corresponde à rubrica, ou {@code null} se não for judicial. */
    static Linha linhaDaRubrica(String codigo, String descricao) {
        if (codigo == null) {
            return null;
        }
        for (Linha linha : LINHAS) {
            if (bateLinha(linha, codigo, descricao)) {
                return linha;
            }
        }
        return null;
    }

    public static String chaveConsolidacao(String codigo, String descricao) {
        String c = codigo == null ? "" : codigo.trim();
        if (ehLinhaJudicial(c, descricao)) {
            return c + "|IR_JUDICIAL";
        }
        return c;
    }

    public static BigDecimal valorMesLinhasJudiciais(List<ConsolidationRow> rubricas, String referencia) {
        if (rubricas == null || referencia == null) {
            return BigDecimal.ZERO;
        }
        BigDecimal soma = BigDecimal.ZERO;
        for (ConsolidationRow row : rubricas) {
            if (!ehLinhaJudicial(row) || row.getValores() == null) {
                continue;
            }
            BigDecimal v = row.getValores().get(referencia);
            if (v != null) {
                soma = soma.add(v);
            }
        }
        return soma;
    }

    public static boolean deveGerarAba(List<ConsolidationRow> rubricas) {
        if (rubricas == null || rubricas.isEmpty()) {
            return false;
        }
        avisarCodigosJudiciaisIgnorados(rubricas);
        for (ConsolidationRow row : rubricas) {
            if (ehLinhaJudicial(row) && temQualquerValor(row)) {
                return true;
            }
        }
        return false;
    }

    /** Código 4326/4426 com valor mas descrição fora do critério: fica nas abas de ano. */
    private static void avisarCodigosJudiciaisIgnorados(List<ConsolidationRow> rubricas) {
        for (ConsolidationRow row : rubricas) {
            if (row == null || row.getCodigo() == null || ehLinhaJudicial(row) || !temQualquerValor(row)) {
                continue;
            }
            String codigo = row.getCodigo().trim();
            if (CODIGO_4326.equals(codigo) || CODIGO_4426.equals(codigo)) {
                log.warn("Rubrica {} '{}' não entrou na aba IR Judicial (descrição fora do critério)",
                        codigo, row.getDescricao());
            }
        }
    }

    /**
     * Soma Jan–Dez do ano, só se código e descrição baterem com a linha judicial.
     * {@code null} quando não há movimento (célula vazia no Excel).
     */
    public static BigDecimal totalAno(List<ConsolidationRow> rubricas, String codigo, String ano) {
        Linha linha = linhaPorCodigo(codigo);
        if (linha == null) {
            return null;
        }
        return totalAno(rubricas, linha, ano);
    }

    public static BigDecimal totalAno(List<ConsolidationRow> rubricas, Linha linha, String ano) {
        if (rubricas == null || linha == null || ano == null || ano.isBlank()) {
            return null;
        }
        BigDecimal soma = BigDecimal.ZERO;
        boolean temValor = false;
        // Soma todas as linhas do código que batem (variações de descrição entram juntas).
        for (ConsolidationRow row : rubricas) {
            if (row == null || !bateLinha(linha, row.getCodigo(), row.getDescricao())) {
                continue;
            }
            Map<String, BigDecimal> valores = row.getValores() != null ? row.getValores() : Collections.emptyMap();
            for (int mes = 1; mes <= 12; mes++) {
                String ref = ano + "-" + String.format("%02d", mes);
                BigDecimal v = valores.get(ref);
                if (v != null && v.compareTo(BigDecimal.ZERO) != 0) {
                    soma = soma.add(v);
                    temValor = true;
                }
            }
        }
        if (!temValor) {
            return null;
        }
        return soma.setScale(2, RM);
    }

    public static String descricao(List<ConsolidationRow> rubricas, Linha linha) {
        return linha.descricaoPadrao();
    }

    public static void preencher(
            Sheet sheet,
            List<ConsolidationRow> rubricas,
            Collection<String> anos,
            CellStyle headerStyle,
            CellStyle numberStyle,
            CellStyle defaultStyle) {

        int colCount = 2 + (anos != null ? anos.size() : 0);
        Row header = sheet.createRow(0);
        Cell codigoH = header.createCell(0);
        codigoH.setCellValue("CÓDIGO");
        codigoH.setCellStyle(headerStyle);
        Cell descH = header.createCell(1);
        descH.setCellValue("DESCRIÇÃO");
        descH.setCellStyle(headerStyle);
        int col = 2;
        if (anos != null) {
            for (String ano : anos) {
                Cell anoH = header.createCell(col++);
                anoH.setCellValue(ano);
                anoH.setCellStyle(headerStyle);
            }
        }

        int rowIdx = 1;
        for (Linha linha : LINHAS) {
            Row data = sheet.createRow(rowIdx++);
            Cell codigoC = data.createCell(0);
            codigoC.setCellValue(linha.codigo());
            codigoC.setCellStyle(defaultStyle);
            Cell descC = data.createCell(1);
            descC.setCellValue(linha.descricaoPadrao());
            descC.setCellStyle(defaultStyle);
            int anoCol = 2;
            if (anos != null) {
                for (String ano : anos) {
                    Cell valorC = data.createCell(anoCol++);
                    BigDecimal total = totalAno(rubricas, linha, ano);
                    if (total != null) {
                        valorC.setCellValue(total.doubleValue());
                        valorC.setCellStyle(numberStyle);
                    } else {
                        valorC.setCellStyle(defaultStyle);
                    }
                }
            }
        }

        sheet.setColumnWidth(0, 4000);
        sheet.setColumnWidth(1, 16000);
        for (int i = 2; i < colCount; i++) {
            sheet.setColumnWidth(i, 3500);
        }
        sheet.createFreezePane(2, 1);
    }

    // =============================================
    // QUADRO DECLARAÇÃO x INFORME (CAIXA / FUNCEF)
    // =============================================

    static final String CNPJ_CAIXA_DIGITOS = "00360305000104";
    static final String CNPJ_FUNCEF_DIGITOS = "00436923000190";
    private static final String FORMATO_CONTABIL =
            "_-\"R$\"* #,##0.00_-;-\"R$\"* #,##0.00_-;_-\"R$\"* \"-\"??_-;_-@_-";

    /** Linha do quadro; valores nulos quando o documento do ano não existe. */
    public record LinhaQuadroRendimentos(
            String anoCalendario, String rotulo, BigDecimal declaracao, BigDecimal informe, BigDecimal valorAMenor) {
    }

    /** Soma os rendimentos PJ do titular pagos pela CAIXA ou pela FUNCEF. */
    public static BigDecimal rendimentosCaixaFuncef(IrpfDeclaracaoData declaracao) {
        if (declaracao == null || declaracao.getRendimentosFontesTitular() == null) {
            return null;
        }
        BigDecimal soma = null;
        for (IrpfDeclaracaoData.FontePagadoraIrpf fonte : declaracao.getRendimentosFontesTitular()) {
            if (fonte == null || fonte.getRendRecebidosPJ() == null || !ehFonteCaixaOuFuncef(fonte)) {
                continue;
            }
            soma = soma == null ? fonte.getRendRecebidosPJ() : soma.add(fonte.getRendRecebidosPJ());
        }
        return soma != null ? soma.setScale(2, RM) : null;
    }

    static boolean ehFonteCaixaOuFuncef(IrpfDeclaracaoData.FontePagadoraIrpf fonte) {
        String digitos = fonte.getCnpjCpf() != null ? fonte.getCnpjCpf().replaceAll("\\D", "") : "";
        if (!digitos.isEmpty()) {
            return CNPJ_CAIXA_DIGITOS.equals(digitos) || CNPJ_FUNCEF_DIGITOS.equals(digitos);
        }
        if (fonte.getNome() == null) {
            return false;
        }
        String nome = normalizeDescricao(fonte.getNome());
        return nome.contains("CAIXA ECON") || nome.contains("FUNCEF") || nome.contains("ECONOMIARIOS FEDERAIS");
    }

    public static boolean temRendimentosInforme(Map<String, InformeRendimentosData> informesPorAno) {
        return informesPorAno != null && informesPorAno.values().stream()
                .anyMatch(i -> i != null && i.getRendimentosTributaveis() != null);
    }

    public static List<LinhaQuadroRendimentos> montarQuadroRendimentos(
            Map<String, IrpfDeclaracaoData> declaracoesPorAno,
            Map<String, InformeRendimentosData> informesPorAno) {
        TreeSet<String> anos = new TreeSet<>();
        Map<String, BigDecimal> declarados = new HashMap<>();
        Map<String, BigDecimal> informados = new HashMap<>();
        if (declaracoesPorAno != null) {
            declaracoesPorAno.forEach((ano, decl) -> {
                BigDecimal v = rendimentosCaixaFuncef(decl);
                if (ano != null && v != null) {
                    anos.add(ano.trim());
                    declarados.put(ano.trim(), v);
                }
            });
        }
        if (informesPorAno != null) {
            informesPorAno.forEach((ano, informe) -> {
                if (ano != null && informe != null && informe.getRendimentosTributaveis() != null) {
                    anos.add(ano.trim());
                    informados.put(ano.trim(), informe.getRendimentosTributaveis().setScale(2, RM));
                }
            });
        }
        List<LinhaQuadroRendimentos> linhas = new ArrayList<>();
        for (String ano : anos) {
            BigDecimal decl = declarados.get(ano);
            BigDecimal inf = informados.get(ano);
            BigDecimal aMenor = decl != null && inf != null
                    ? inf.subtract(decl).max(BigDecimal.ZERO).setScale(2, RM)
                    : null;
            linhas.add(new LinhaQuadroRendimentos(ano, rotuloExercicio(ano), decl, inf, aMenor));
        }
        return linhas;
    }

    /** "2019" → "2020/2019" (exercício/ano-calendário). */
    static String rotuloExercicio(String anoCalendario) {
        try {
            int ano = Integer.parseInt(anoCalendario.trim());
            return (ano + 1) + "/" + ano;
        } catch (NumberFormatException ex) {
            return anoCalendario;
        }
    }

    /**
     * Desenha o quadro a partir de {@code startRow} (colunas A–E).
     *
     * @return próxima linha livre
     */
    public static int preencherQuadroRendimentos(
            Sheet sheet, int startRow,
            Map<String, IrpfDeclaracaoData> declaracoesPorAno,
            Map<String, InformeRendimentosData> informesPorAno) {
        List<LinhaQuadroRendimentos> linhas = montarQuadroRendimentos(declaracoesPorAno, informesPorAno);
        Workbook wb = sheet.getWorkbook();

        Font negrito = wb.createFont();
        negrito.setBold(true);
        CellStyle headerStyle = comBorda(wb.createCellStyle());
        headerStyle.setFont(negrito);
        headerStyle.setWrapText(true);
        headerStyle.setAlignment(HorizontalAlignment.CENTER);
        headerStyle.setVerticalAlignment(VerticalAlignment.CENTER);

        CellStyle anoStyle = comBorda(wb.createCellStyle());
        anoStyle.setFont(negrito);
        anoStyle.setAlignment(HorizontalAlignment.CENTER);

        CellStyle valorStyle = comBorda(wb.createCellStyle());
        valorStyle.setDataFormat(wb.createDataFormat().getFormat(FORMATO_CONTABIL));

        CellStyle vazioStyle = comBorda(wb.createCellStyle());

        int rowIdx = startRow;
        Row header = sheet.createRow(rowIdx++);
        header.setHeightInPoints(45);
        celula(header, 0, "Ano/Exercício", headerStyle);
        celula(header, 1, "Rendimentos Tributáveis Conforme Declaração Ajuste Anual", headerStyle);
        celula(header, 2, "Rendimentos Tributáveis Conforme Informe de Rendimentos FUNCEF ou CAIXA", headerStyle);
        celula(header, 3, "Valor a Menor Lançado nas Declarações de IR", headerStyle);
        celula(header, 4, "Cenários", headerStyle);

        for (LinhaQuadroRendimentos linha : linhas) {
            Row row = sheet.createRow(rowIdx++);
            celula(row, 0, linha.rotulo(), anoStyle);
            valor(row, 1, linha.declaracao(), valorStyle, vazioStyle);
            valor(row, 2, linha.informe(), valorStyle, vazioStyle);
            valor(row, 3, linha.valorAMenor(), valorStyle, vazioStyle);
            row.createCell(4).setCellStyle(vazioStyle);
        }

        sheet.setColumnWidth(2, Math.max(sheet.getColumnWidth(2), 9000));
        sheet.setColumnWidth(3, Math.max(sheet.getColumnWidth(3), 6000));
        sheet.setColumnWidth(4, Math.max(sheet.getColumnWidth(4), 9000));
        return rowIdx;
    }

    private static CellStyle comBorda(CellStyle style) {
        style.setBorderTop(BorderStyle.THIN);
        style.setBorderBottom(BorderStyle.THIN);
        style.setBorderLeft(BorderStyle.THIN);
        style.setBorderRight(BorderStyle.THIN);
        return style;
    }

    private static void celula(Row row, int col, String texto, CellStyle style) {
        Cell cell = row.createCell(col);
        cell.setCellValue(texto);
        cell.setCellStyle(style);
    }

    private static void valor(Row row, int col, BigDecimal v, CellStyle valorStyle, CellStyle vazioStyle) {
        Cell cell = row.createCell(col);
        if (v != null) {
            cell.setCellValue(v.doubleValue());
            cell.setCellStyle(valorStyle);
        } else {
            cell.setCellStyle(vazioStyle);
        }
    }

    static Linha linhaPorCodigo(String codigo) {
        if (codigo == null) {
            return null;
        }
        for (Linha linha : LINHAS) {
            if (linha.codigo().equals(codigo.trim())) {
                return linha;
            }
        }
        return null;
    }

    static boolean descricaoBate(String extraida, String esperada) {
        return normalizeDescricao(esperada).equals(normalizeDescricao(extraida));
    }

    static String normalizeDescricao(String descricao) {
        String n = RubricaValidator.normalizeForMatch(descricao);
        n = Normalizer.normalize(n, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        n = n.replace('-', ' ').replace('\u2013', ' ').replace('\u2014', ' ').replace('.', ' ');
        return n.replaceAll("\\s+", " ").trim();
    }

    private static boolean temQualquerValor(ConsolidationRow row) {
        Map<String, BigDecimal> valores = row.getValores();
        if (valores == null || valores.isEmpty()) {
            return false;
        }
        for (BigDecimal v : valores.values()) {
            if (v != null && v.compareTo(BigDecimal.ZERO) != 0) {
                return true;
            }
        }
        return false;
    }
}

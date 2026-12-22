package br.com.verticelabs.pdfprocessor.infrastructure.pdf;

import br.com.verticelabs.pdfprocessor.domain.model.InformeRendimentosData;
import br.com.verticelabs.pdfprocessor.domain.model.InformeRendimentosData.InformacaoComplementarJudiciaria;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Extrai cabeçalho e seção 7 (Proc.Jud. / Contr. Extr. / IRRF) do comprovante
 * Funcef de rendimentos pagos e retenção de IR na fonte.
 */
@Component
public class InformeRendimentosFuncefExtractor {

    private static final Pattern CNPJ = Pattern.compile(
            "\\b(\\d{2}\\.\\d{3}\\.\\d{3}/\\d{4}-\\d{2})\\b");
    private static final Pattern CPF = Pattern.compile(
            "\\b(\\d{3}\\.\\d{3}\\.\\d{3}-\\d{2})\\b");
    /** Layout FUNCEF ≥ 2021: "CNPJ Exercício Ano-Calendário 00.436.923/0001-90 2022 2021" (2º ano = ano-calendário). */
    private static final Pattern EXERCICIO_ANO_CALENDARIO = Pattern.compile(
            "Exerc[ií]cio\\s+Ano[\\s-]+Calend[aá]rio.*?\\b(20\\d{2})\\s+(20\\d{2})\\b",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.DOTALL);
    private static final Pattern ANO_CALENDARIO = Pattern.compile(
            "Ano[\\s-]+Calend[aá]rio\\s+(\\d{4})", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern ANO_BASE = Pattern.compile(
            "Ano\\s+Base\\s*:?\\s*(\\d{4})", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    /** FUNCEF: "01. Total dos Rendimentos Tributáveis 119.981,55 119.981,55" (1º valor = coluna FUNCEF). */
    private static final Pattern RENDIMENTOS_TRIBUTAVEIS_FUNCEF = Pattern.compile(
            "01\\.\\s*Total\\s+dos\\s+Rendimentos\\s+Tribut[aá]veis\\s+([\\d.]+,\\d{2})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    /** CAIXA: "Total dos rendimentos (inclusive férias) 239.558,62" (não casa a linha do RRA). */
    private static final Pattern RENDIMENTOS_TRIBUTAVEIS_CAIXA = Pattern.compile(
            "Total\\s+dos\\s+rendimentos\\s+\\(inclusive\\s+f[eé]rias\\)\\s+([\\d.]+,\\d{2})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final String CNPJ_CAIXA = "00.360.305/0001-04";
    private static final String RAZAO_CAIXA = "CAIXA ECONOMICA FEDERAL";
    private static final Pattern RAZAO_SOCIAL = Pattern.compile(
            "Raz[aã]o\\s+Social\\s+(FUNDA[CÇ][AÃ]O\\s+DOS\\s+ECONOMI[AÁ]RIOS\\s+FEDERAIS)",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern NOME_APOS_CPF = Pattern.compile(
            "\\d{3}\\.\\d{3}\\.\\d{3}-\\d{2}\\s+([A-ZÁÉÍÓÚÂÊÔÃÕÇÜ][A-ZÁÉÍÓÚÂÊÔÃÕÇÜ\\s.'-]+?)(?=\\s+NATUREZA|\\s+\\d\\.\\s|$)",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern NOME_COMPLETO_LABEL = Pattern.compile(
            "NOME\\s+COMPLETO\\s+([A-ZÁÉÍÓÚÂÊÔÃÕÇÜ][A-ZÁÉÍÓÚÂÊÔÃÕÇÜ\\s.'-]+?)(?=\\s+NATUREZA|\\s+\\d\\.\\s|$)",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern NATUREZA = Pattern.compile(
            "NATUREZA\\s+DO\\s+RENDIMENTO\\s+(.+?)(?=\\s+3\\.\\s+RENDIMENTOS|\\s+\\d\\.\\s|$)",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern SECAO_7 = Pattern.compile(
            "7\\.\\s*INFORMA[CÇ][OÕ]ES\\s+COMPLEMENTARES\\s*(.+?)(?=\\s*8\\.\\s*RESPONS[AÁ]VEL|$)",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.DOTALL);
    /**
     * Linha judicial após colapso de whitespace. Aceita layout abreviado (≤ 2020: "Proc.Jud. ... Contr. Extr.: ...")
     * e por extenso (≥ 2021: "Processo Judicial ... Contribuição Extraordinária: R$ ... IRRF (depósito judicial): R$ ...").
     */
    private static final Pattern PROC_JUD = Pattern.compile(
            "(?:Proc\\.\\s*Jud\\.|Processo\\s+Judicial)\\s*"
                    + "([\\d.-]+)\\s*-\\s*"
                    + "(\\d{2}/\\d{2}/\\d{4})\\s*-\\s*"
                    + "(\\d+)\\s*-\\s*"
                    + "([^-]+?)\\s*-\\s*"
                    + "(?:Contr\\.?\\s*Extr\\.?|Contribui[cç][aã]o\\s+Extraordin[aá]ria)\\s*:?\\s*(?:R\\$\\s*)?([\\d.]+,\\d{2})\\s*-\\s*"
                    + "IRRF\\s*(?:\\(dep[oó]sito\\s+judicial\\)\\s*)?:?\\s*(?:R\\$\\s*)?([\\d.]+,\\d{2})\\s*-\\s*"
                    + "(?:Contr\\.?\\s*Extr\\.?|Contribui[cç][aã]o\\s+Extraordin[aá]ria)\\s*13\\s*[º°o]?\\s*:?\\s*(?:R\\$\\s*)?([\\d.]+,\\d{2})\\s*-\\s*"
                    + "IRRF\\s*13\\s*[º°o]?\\s*(?:\\(dep[oó]sito\\s+judicial\\)\\s*)?:?\\s*(?:R\\$\\s*)?([\\d.]+,\\d{2})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    public InformeRendimentosData extract(String pdfText) {
        if (pdfText == null || pdfText.isBlank()) {
            return InformeRendimentosData.builder().informacoesComplementares(List.of()).build();
        }

        String collapsed = collapseWhitespace(pdfText);

        String cnpj = firstGroup(CNPJ, collapsed);
        String razao = firstGroup(RAZAO_SOCIAL, collapsed);
        if (razao == null && ehCaixa(cnpj, collapsed)) {
            // Comprovante CAIXA cita a FUNCEF no rodapé (prev. complementar): não é a fonte.
            razao = RAZAO_CAIXA;
        }
        if (razao == null && collapsed.toUpperCase().contains("FUNDA")) {
            Matcher m = Pattern.compile(
                    "(FUNDA[CÇ][AÃ]O\\s+DOS\\s+ECONOMI[AÁ]RIOS\\s+FEDERAIS)",
                    Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE).matcher(collapsed);
            if (m.find()) {
                razao = m.group(1).trim();
            }
        }

        String ano = null;
        Matcher exAno = EXERCICIO_ANO_CALENDARIO.matcher(collapsed);
        if (exAno.find()) {
            ano = exAno.group(2);
        }
        if (ano == null) {
            ano = firstGroup(ANO_CALENDARIO, collapsed);
        }
        if (ano == null) {
            ano = firstGroup(ANO_BASE, collapsed);
        }
        if (ano == null) {
            // Layout com labels e valores em linhas separadas: "Ano Calendário" ... "2018"
            Matcher m = Pattern.compile(
                    "Ano[\\s-]+Calend[aá]rio.*?\\b(20\\d{2})\\b",
                    Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.DOTALL).matcher(collapsed);
            if (m.find()) {
                ano = m.group(1);
            }
        }

        String cpf = firstGroup(CPF, collapsed);
        String nome = firstGroup(NOME_APOS_CPF, collapsed);
        if (nome == null) {
            nome = firstGroup(NOME_COMPLETO_LABEL, collapsed);
        }
        if (nome != null) {
            nome = nome.replaceAll("\\s+", " ").trim();
        }
        String natureza = firstGroup(NATUREZA, collapsed);
        if (natureza != null) {
            natureza = natureza.replaceAll("\\s+", " ").trim();
        }

        String secao7Raw = null;
        List<InformacaoComplementarJudiciaria> infos = new ArrayList<>();
        Matcher secaoMatcher = SECAO_7.matcher(collapsed);
        if (secaoMatcher.find()) {
            secao7Raw = secaoMatcher.group(1).trim();
            Matcher proc = PROC_JUD.matcher(secao7Raw);
            while (proc.find()) {
                infos.add(InformacaoComplementarJudiciaria.builder()
                        .numeroProcesso(proc.group(1).trim())
                        .data(proc.group(2).trim())
                        .codigo(proc.group(3).trim())
                        .varaOuLocal(proc.group(4).trim().replaceAll("\\s+", " "))
                        .contrExtr(parseBrMoney(proc.group(5)))
                        .irrf(parseBrMoney(proc.group(6)))
                        .contrExtr13(parseBrMoney(proc.group(7)))
                        .irrf13(parseBrMoney(proc.group(8)))
                        .build());
            }
        }

        return InformeRendimentosData.builder()
                .cnpjFontePagadora(cnpj)
                .razaoSocialFontePagadora(razao)
                .anoCalendario(ano)
                .cpfBeneficiario(cpf)
                .nomeBeneficiario(nome)
                .naturezaRendimento(natureza)
                .rendimentosTributaveis(extrairRendimentosTributaveis(collapsed))
                .informacoesComplementaresRaw(secao7Raw)
                .informacoesComplementares(infos)
                .build();
    }

    static BigDecimal extrairRendimentosTributaveis(String collapsed) {
        String valor = firstGroup(RENDIMENTOS_TRIBUTAVEIS_FUNCEF, collapsed);
        if (valor == null) {
            valor = firstGroup(RENDIMENTOS_TRIBUTAVEIS_CAIXA, collapsed);
        }
        return parseBrMoney(valor);
    }

    private static boolean ehCaixa(String cnpj, String collapsed) {
        if (CNPJ_CAIXA.equals(cnpj)) {
            return true;
        }
        String upper = stripAccents(collapsed).toUpperCase();
        int bloco2 = upper.indexOf("PESSOA FISICA BENEFICIARI");
        String cabecalho = bloco2 > 0 ? upper.substring(0, bloco2) : upper;
        return cabecalho.contains(RAZAO_CAIXA);
    }

    static String collapseWhitespace(String text) {
        // Normaliza quebras e NBSP; mantém acentos (útil para º).
        String normalized = text.replace('\u00A0', ' ').replace('\uFEFF', ' ');
        return normalized.replaceAll("\\s+", " ").trim();
    }

    static BigDecimal parseBrMoney(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String cleaned = raw.trim().replace(".", "").replace(",", ".");
        return new BigDecimal(cleaned);
    }

    private static String firstGroup(Pattern pattern, String text) {
        Matcher m = pattern.matcher(text);
        return m.find() ? m.group(1).trim() : null;
    }

    /** Normaliza texto para comparação de detecção (sem acentos). */
    public static String stripAccents(String input) {
        if (input == null) {
            return "";
        }
        String n = Normalizer.normalize(input, Normalizer.Form.NFD);
        return n.replaceAll("\\p{M}+", "");
    }
}

package br.com.verticelabs.pdfprocessor.infrastructure.incometax;

import br.com.verticelabs.pdfprocessor.application.incometax.IrpfDeclaracaoConsistencia;
import br.com.verticelabs.pdfprocessor.domain.model.IrpfDeclaracaoData;
import br.com.verticelabs.pdfprocessor.domain.service.ITextIncomeTaxService;
import br.com.verticelabs.pdfprocessor.domain.service.IncomeTaxDeclarationService;
import com.itextpdf.kernel.pdf.PdfDocument;
import com.itextpdf.kernel.pdf.PdfReader;
import com.itextpdf.kernel.pdf.canvas.parser.PdfTextExtractor;
import com.itextpdf.kernel.pdf.canvas.parser.listener.LocationTextExtractionStrategy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import br.com.verticelabs.pdfprocessor.domain.service.IncomeTaxDeclarationService.IncomeTaxInfo.DependenteInfo;
import br.com.verticelabs.pdfprocessor.domain.service.IncomeTaxDeclarationService.IncomeTaxInfo.DoacaoEfetuada;
import br.com.verticelabs.pdfprocessor.domain.service.IncomeTaxDeclarationService.IncomeTaxInfo.FontePagadora;
import br.com.verticelabs.pdfprocessor.domain.service.IncomeTaxDeclarationService.IncomeTaxInfo.PagamentoEfetuado;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Implementação do serviço de extração de declarações de IR usando iText 8.
 * Usa LocationTextExtractionStrategy para melhor extração de PDFs com layouts
 * complexos.
 */
@Slf4j
@Service
public class ITextIncomeTaxServiceImpl implements ITextIncomeTaxService {

    // ==========================================
    // PADRÕES REGEX PARA EXTRAÇÃO
    // ==========================================

    // Dados Básicos
    // Nota: usar '.' para letras acentuadas (ex: á/Á, í/Í) porque CASE_INSENSITIVE
    // do Java só faz case-fold ASCII — sem UNICODE_CASE, 'í' não casa com 'Í'.
    private static final Pattern ANO_CALENDARIO_PATTERN = Pattern.compile(
            "(?i)ano[\\s.-]*calend.rio[\\s:]*([\\d]{4})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Pattern EXERCICIO_PATTERN = Pattern.compile(
            "(?i)exerc.cio[\\s:]*([\\d]{4})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Pattern NOME_PATTERN = Pattern.compile(
            "(?i)nome[\\s:]+([A-ZÁÉÍÓÚÀÈÌÒÙÂÊÎÔÛÃÕÇ][A-ZÁÉÍÓÚÀÈÌÒÙÂÊÎÔÛÃÕÇa-záéíóúàèìòùâêîôûãõç\\s]+?)(?=\\s*(?:CPF|\\d{3}\\.\\d{3}|$))",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.MULTILINE);

    private static final Pattern CPF_PATTERN = Pattern.compile(
            "(\\d{3}\\.\\d{3}\\.\\d{3}-\\d{2})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    // IMPOSTO DEVIDO
    private static final Pattern BASE_CALCULO_IMPOSTO_PATTERN = Pattern.compile(
            "(?i)base\\s+de\\s+c[aá]lculo\\s+do\\s+imposto[\\s\\S]*?([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Pattern IMPOSTO_DEVIDO_PATTERN = Pattern.compile(
            "(?i)imposto\\s+devido(?![\\s]*(I|II|RRA))[\\s\\S]*?([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Pattern DEDUCAO_INCENTIVO_PATTERN = Pattern.compile(
            "(?i)dedu[çc][ãa]o\\s+de\\s+incentivo[\\s\\S]*?([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    /**
     * Imposto devido I na mesma linha do rótulo (não cruzar newline — evita falso
     * positivo com o "I" de "IMPOSTO A RESTITUIR" após o cabeçalho "IMPOSTO DEVIDO").
     */
    private static final Pattern IMPOSTO_DEVIDO_I_PATTERN = Pattern.compile(
            "(?i)imposto\\s+devido\\s+I(?![I\\w])[ \\t]*([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Pattern IMPOSTO_DEVIDO_I_NEXT_LINE_PATTERN = Pattern.compile(
            "(?i)imposto\\s+devido\\s+I(?![I\\w])\\s*[\\r\\n]+\\s*([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Pattern CONTRIBUICAO_PREV_EMPREGADOR_DOMESTICO_PATTERN = Pattern.compile(
            "(?i)contribui[çc][ãa]o\\s+prev[\\s\\S]*?empregador\\s+dom[eé]stico[\\s\\S]*?([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Pattern IMPOSTO_DEVIDO_II_PATTERN = Pattern.compile(
            "(?i)imposto\\s+devido\\s+II[\\s\\S]*?([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Pattern IMPOSTO_DEVIDO_RRA_PATTERN = Pattern.compile(
            "(?i)imposto\\s+devido\\s+RRA[\\s\\S]*?([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    /** Ex.: "Imposto Lei 14.754/2023 86,59" ou "Imposto devido Lei 14.754/2023". */
    private static final Pattern IMPOSTO_DEVIDO_LEI_14754_PATTERN = Pattern.compile(
            "(?i)imposto\\s+(?:devido\\s+)?Lei\\s*14[.,]?754(?:/2023)?[\\s\\S]*?([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Pattern TOTAL_IMPOSTO_DEVIDO_PATTERN = Pattern.compile(
            "(?i)total\\s+do\\s+imposto\\s+devido[\\s\\S]*?([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Pattern SALDO_IMPOSTO_PAGAR_PATTERN = Pattern.compile(
            "(?i)saldo\\s+(?:de\\s+)?imposto\\s+a\\s+pagar[\\s\\S]*?([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    // Rendimentos e Deduções
    // Padrão para capturar o TOTAL de RENDIMENTOS TRIBUTÁVEIS
    // Texto: "TOTAL\r\n168.097,04" após a seção RENDIMENTOS TRIBUTÁVEIS
    // 'TRIBUT.VEIS' cobre TRIBUTÁVEIS (Á maiúsculo não é casado por CASE_INSENSITIVE sem UNICODE_CASE)
    private static final Pattern RENDIMENTOS_TRIBUTAVEIS_TOTAL_PATTERN = Pattern.compile(
            "(?i)RENDIMENTOS\\s+TRIBUT.VEIS[\\s\\S]*?TOTAL[\\r\\n\\s]+([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    // Padrão alternativo: buscar pela última ocorrência de TOTAL na seção
    private static final Pattern RENDIMENTOS_TRIBUTAVEIS_PATTERN = Pattern.compile(
            "(?i)(?:total\\s+de\\s+)?rendimentos\\s+tribut.veis[^\\d]*([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    // 'DEDU..ES' cobre DEDUÇÕES (Ç e Õ maiúsculos)
    private static final Pattern DEDUCOES_TOTAL_PATTERN = Pattern.compile(
            "(?i)DEDU..ES[\\s\\S]*?TOTAL[\\r\\n\\s]+([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Pattern IMPOSTO_RETIDO_FONTE_TITULAR_PATTERN = Pattern.compile(
            "(?i)imposto\\s+retido\\s+na\\s+fonte\\s+do\\s+titular[\\s\\S]*?([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Pattern IMPOSTO_PAGO_TOTAL_PATTERN = Pattern.compile(
            "(?i)total\\s+do\\s+imposto\\s+pago[\\s\\S]*?([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Pattern IMPOSTO_RESTITUIR_PATTERN = Pattern.compile(
            "(?i)imposto\\s+a\\s+restituir[\\s\\S]*?([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    // DEDUÇÕES Individuais
    //
    // OFICIAL cobre dois layouts:
    //   • SIMPLIFICADO / antigo: "Contribuição à previdência oficial"
    //   • DEDUÇÕES LEGAIS:       "Contribuições às previdências oficial e complementar aberta ou
    //                             fechada de que trata o § 15 do art. 40 da CF/1988
    //                             (até o limite do patrocinador)"
    //
    // 'contribui[çc].(?:es|o)' casa tanto com "contribuição" (ã+o) quanto com "contribuições" (õ+es).
    // A negative-lookahead '(?!\\s*\\(?[Rr]endimentos)' impede casar com a linha RRA logo abaixo.
    private static final Pattern DEDUCOES_CONTRIB_PREV_OFICIAL_PATTERN = Pattern.compile(
            "(?i)contribui[çc].(?:es|o)\\s+[àa]s?\\s+previd[êe]ncias?\\s+oficial(?!\\s*\\(?[Rr]endimentos)[\\s\\S]*?([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    // RRA cobre dois formatos do label:
    //   • antigo:       "Contribuição à previdência oficial (RRA)"
    //   • DEDUÇÕES LEGAIS: "Contribuição à previdência oficial (Rendimentos recebidos acumuladamente)"
    private static final Pattern DEDUCOES_CONTRIB_PREV_RRA_PATTERN = Pattern.compile(
            "(?i)contribui[çc][ãa]o\\s+[àa]\\s+previd[êe]ncia\\s+oficial\\s*\\(?(?:RRA|[Rr]endimentos\\s+recebidos\\s+acumuladamente)\\)?[\\s\\S]*?([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    // PGBL/prev. privada dedutível — linha "acima do limite do patrocinador" ou "privada, e Fapi"
    private static final Pattern DEDUCOES_CONTRIB_PREV_COMPL_ACIMA_LIMITE_PATTERN = Pattern.compile(
            "(?i)contribui[çc][ãa]o\\s+[àa]\\s+(?:previd[êe]ncia|prev\\.)\\s+complementar[\\s\\S]*?"
                    + "(?:acima\\s+do\\s+limite|privada|\\bFapi\\b)[\\s\\S]*?([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    // Fallback genérico — exclui linha "até o limite do patrocinador" (prev. oficial + compl. pública)
    private static final Pattern DEDUCOES_CONTRIB_PREV_COMPL_PATTERN = Pattern.compile(
            "(?i)contribui[çc][ãa]o\\s+[àa]\\s+(?:previd[êe]ncia|prev\\.)\\s+complementar"
                    + "(?!\\s+p[úu]blica\\s*\\([^)]*at[ée]\\s+o\\s+limite)[\\s\\S]*?([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    // Linha DEDUÇÕES "Dependentes 2.275,08" (ou valor na linha seguinte).
    // Não usa [\\s\\S]*?: em Simplificado o RESUMO vem depois de "RENDA VARIÁVEL - DEPENDENTES"
    // e o próximo número é o total de rendimentos (Edirce 2019: 170.498,81).
    private static final Pattern DEDUCOES_DEPENDENTES_PATTERN = Pattern.compile(
            "(?i)(?<!pelos\\s)(?<!pelo\\s)(?<!dos\\s)(?<!do\\s)(?<!com\\s)(?<!-\\s)\\bdependentes\\b"
                    + "(?!\\s+(?:pelo|pelos|do|dos|com)\\b)[ \\t]*+(?:\\r?\\n[ \\t]*)?"
                    + "([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Pattern DEDUCOES_INSTRUCAO_PATTERN = Pattern.compile(
            "(?i)despesas\\s+com\\s+instru[çc][ãa]o[\\s\\S]*?([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Pattern DEDUCOES_MEDICAS_PATTERN = Pattern.compile(
            "(?i)despesas\\s+m[eé]dicas[\\s\\S]*?([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Pattern DEDUCOES_PENSAO_JUDICIAL_PATTERN = Pattern.compile(
            "(?i)pens[ãa]o\\s+aliment[íi]cia\\s+judicial(?!\\s*\\()[\\s\\S]*?([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Pattern DEDUCOES_PENSAO_ESCRITURA_PATTERN = Pattern.compile(
            "(?i)pens[ãa]o\\s+aliment[íi]cia\\s+por\\s+escritura[\\s\\S]*?([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    // RRA cobre dois formatos:
    //   • antigo:          "Pensão alimentícia judicial (RRA)"
    //   • DEDUÇÕES LEGAIS: "Pensão alimentícia judicial (Rendimentos recebidos acumuladamente)"
    private static final Pattern DEDUCOES_PENSAO_RRA_PATTERN = Pattern.compile(
            "(?i)pens[ãa]o\\s+aliment[íi]cia\\s+judicial\\s*\\(?(?:RRA|[Rr]endimentos\\s+recebidos\\s+acumuladamente)\\)?[\\s\\S]*?([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Pattern DEDUCOES_LIVRO_CAIXA_PATTERN = Pattern.compile(
            "(?i)livro\\s+caixa[\\s\\S]*?([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    // IMPOSTO PAGO Individuais
    private static final Pattern IMPOSTO_RETIDO_FONTE_DEPENDENTES_PATTERN = Pattern.compile(
            "(?i)imp\\.?\\s+retido\\s+na\\s+fonte\\s+dos\\s+dependentes[\\s\\S]*?([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Pattern CARNE_LEAO_TITULAR_PATTERN = Pattern.compile(
            "(?i)carn[êe]-?le[ãa]o\\s+do\\s+titular[\\s\\S]*?([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Pattern CARNE_LEAO_DEPENDENTES_PATTERN = Pattern.compile(
            "(?i)carn[êe]-?le[ãa]o\\s+dos\\s+dependentes[\\s\\S]*?([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Pattern IMPOSTO_COMPLEMENTAR_PATTERN = Pattern.compile(
            "(?i)imposto\\s+complementar[\\s\\S]*?([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Pattern IMPOSTO_PAGO_EXTERIOR_PATTERN = Pattern.compile(
            "(?i)imposto\\s+pago\\s+no\\s+exterior[\\s\\S]*?([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Pattern IMPOSTO_RETIDO_FONTE_LEI_11033_PATTERN = Pattern.compile(
            "(?i)imposto\\s+retido\\s+na\\s+fonte\\s*\\(?Lei[\\s\\S]*?11\\.?033[\\s\\S]*?([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Pattern IMPOSTO_RETIDO_RRA_PATTERN = Pattern.compile(
            "(?i)imposto\\s+retido\\s+RRA[\\s\\S]*?([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    // Campos 2017+ (Desconto Simplificado — ver extractDescontoSimplificadoResumo)
    private static final Pattern ALIQUOTA_EFETIVA_PATTERN = Pattern.compile(
            "(?i)al.quota\\s+efetiva[\\s\\S]*?([\\d]{1,3},\\d{2})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    // ==========================================
    // NOVOS PADRÕES — IDENTIFICAÇÃO E RESUMO
    // ==========================================

    // Tipo de tributação — detectar o cabeçalho do RESUMO
    // Usa '.' para acentos e UNICODE_CASE para garantir case-insensitive com Unicode
    private static final Pattern TIPO_TRIBUTACAO_SIMPLIFICADO_PATTERN = Pattern.compile(
            "TRIBUTA..O\\s+UTILIZANDO\\s+O\\s+DESCONTO\\s+SIMPLIFICADO",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Pattern TIPO_TRIBUTACAO_COMPLETO_PATTERN = Pattern.compile(
            "(?:TRIBUTA..O\\s+(?:COM|UTILIZANDO\\s+AS)\\s+DEDU..ES\\s+LEGAIS|DEDU..ES\\s+LEGAIS)",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    // Dados de identificação (página 1)
    private static final Pattern DATA_NASCIMENTO_PATTERN = Pattern.compile(
            "(?i)data\\s+de\\s+nascimento[\\s:]*([\\d]{2}/[\\d]{2}/[\\d]{4})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    // 't.tulo' cobre Título/TÍTULO — UNICODE_CASE para 'í'/'Í'
    private static final Pattern TITULO_ELEITORAL_PATTERN = Pattern.compile(
            "(?i)t.tulo\\s+eleitoral[\\s:]*([\\d]+)",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    // 'declara..o' cobre declaração/DECLARAÇÃO
    private static final Pattern TIPO_DECLARACAO_PATTERN = Pattern.compile(
            "(?i)tipo\\s+de\\s+declara..o[\\s:\\r\\n]*((?:declara..o|retifica)[^\\n\\r]+)",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Pattern DATA_ENTREGA_PATTERN = Pattern.compile(
            "(?i)data/hora\\s+da\\s+entrega[\\s:]*([\\d]{2}/[\\d]{2}/[\\d]{4}\\s+.s\\s+[\\d]{2}:[\\d]{2}:[\\d]{2})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    /** Número de controle da declaração gerado pela Receita Federal. */
    private static final Pattern CONTROLE_PATTERN = Pattern.compile(
            "(?i)controle[:\\s]*(\\d{10,20})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    // Evolução patrimonial — dois valores para bens (anterior e atual)
    private static final Pattern BENS_DIREITOS_PATTERN = Pattern.compile(
            "(?i)bens\\s+e\\s+direitos\\s+em\\s+31/12/\\d{4}[\\s\\r\\n]+([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.MULTILINE);

    // 'd.vidas' cobre dívidas/DÍVIDAS; '.nus' cobre ônus/ÔNUS
    private static final Pattern DIVIDAS_ONUS_PATTERN = Pattern.compile(
            "(?i)d.vidas\\s+e\\s+.nus\\s+reais\\s+em\\s+31/12/\\d{4}[\\s\\r\\n]+([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.MULTILINE);

    // Outras informações do RESUMO
    // 'n.o' cobre não/NÃO; 'tribut.veis' cobre tributáveis/TRIBUTÁVEIS
    private static final Pattern RENDIMENTOS_ISENTOS_PATTERN = Pattern.compile(
            "(?i)rendimentos\\s+isentos\\s+e\\s+n.o\\s+tribut.veis[\\s\\r\\n]+([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.MULTILINE);

    // 'tributa..o' cobre tributação/TRIBUTAÇÃO
    private static final Pattern RENDIMENTOS_TRIB_EXCLUSIVA_PATTERN = Pattern.compile(
            "(?i)rendimentos\\s+sujeitos\\s+.\\s+tributa..o\\s+exclusiva[^\\d\\r\\n]*[\\r\\n]+([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.MULTILINE);

    // Pagamentos efetuados — captura código, nome, cnpj/cpf, valor (layout PDF: cada dado em linha separada)
    private static final Pattern PAGAMENTOS_SECTION_PATTERN = Pattern.compile(
            "(?i)PAGAMENTOS\\s+EFETUADOS[\\s\\S]*?(?=DOAS?[ÕO]ES|DECLARA[ÇC][ÃA]O\\s+DE\\s+BENS|$)",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    // ==========================================
    // PADRÕES — LINHAS INDIVIDUAIS DE RENDIMENTOS TRIBUTÁVEIS (RESUMO)
    // ==========================================

    private static final Pattern REND_PJ_TITULAR_PATTERN = Pattern.compile(
            "(?i)recebidos\\s+de\\s+pessoa\\s+jur.dica\\s+pelo\\s+titular[\\s\\S]*?([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Pattern REND_PJ_DEPENDENTES_PATTERN = Pattern.compile(
            "(?i)recebidos\\s+de\\s+pessoa\\s+jur.dica\\s+pelos\\s+dependentes[\\s\\S]*?([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Pattern REND_PF_TITULAR_PATTERN = Pattern.compile(
            "(?i)recebidos\\s+de\\s+pessoa\\s+f.sica.exterior\\s+pelo\\s+titular[\\s\\S]*?([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Pattern REND_PF_DEPENDENTES_PATTERN = Pattern.compile(
            "(?i)recebidos\\s+de\\s+pessoa\\s+f.sica.exterior\\s+pelos\\s+dependentes[\\s\\S]*?([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Pattern RESULTADO_ATIVIDADE_RURAL_PATTERN = Pattern.compile(
            "(?i)resultado\\s+tribut.vel\\s+da\\s+atividade\\s+rural[\\s\\S]*?([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Pattern REND_ACUMULADOS_TITULAR_PATTERN = Pattern.compile(
            "(?i)recebidos\\s+acumuladamente\\s+pelo\\s+titular[\\s\\S]*?([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Pattern REND_ACUMULADOS_DEPENDENTES_PATTERN = Pattern.compile(
            "(?i)recebidos\\s+acumuladamente\\s+pelos\\s+dependentes[\\s\\S]*?([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    // ==========================================
    // PADRÕES — OUTRAS INFORMAÇÕES (RESUMO)
    // ==========================================

    private static final Pattern IMPOSTO_PAGO_GANHOS_CAPITAL_PATTERN = Pattern.compile(
            "(?i)imposto\\s+pago\\s+sobre\\s+ganhos\\s+de\\s+capital(?!\\s+moeda)[\\s\\S]*?([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Pattern IMPOSTO_DEVIDO_GANHOS_CAPITAL_PATTERN = Pattern.compile(
            "(?i)imposto\\s+devido\\s+sobre\\s+ganhos\\s+de\\s+capital(?!\\s+moeda|\\s+l.quidos)[\\s\\S]*?([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Pattern IMPOSTO_DEVIDO_GANHOS_CAPITAL_MOEDA_PATTERN = Pattern.compile(
            "(?i)imposto\\s+devido\\s+sobre\\s+ganhos\\s+de\\s+capital\\s+moeda\\s+estrangeira[\\s\\S]*?([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Pattern IMPOSTO_PAGO_GANHOS_CAPITAL_MOEDA_PATTERN = Pattern.compile(
            "(?i)imposto\\s+pago\\s+(?:sobre\\s+)?ganhos?\\s+de\\s+capital\\s+moeda\\s+estrangeira[\\s\\S]*?([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Pattern IMPOSTO_PAGO_RENDA_VARIAVEL_PATTERN = Pattern.compile(
            "(?i)imposto\\s+pago\\s+sobre\\s+renda\\s+vari.vel[\\s\\S]*?([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Pattern IMPOSTO_DEVIDO_GANHOS_LIQUIDOS_RV_PATTERN = Pattern.compile(
            "(?i)imposto\\s+devido\\s+sobre\\s+ganhos\\s+l.quidos[\\s\\S]*?([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Pattern IMPOSTO_PAGAR_GANHO_CAPITAL_MOEDA_ESPECIE_PATTERN = Pattern.compile(
            "(?i)imposto\\s+a\\s+pagar\\s+sobre\\s+o\\s+ganho\\s+de\\s+capital[\\s\\S]*?esp.cie[\\s\\S]*?([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Pattern REND_TRIBUTAVEIS_EXIG_SUSPENSA_PATTERN = Pattern.compile(
            "(?i)rendimentos\\s+tribut.veis[^\\n]*exigibilidade\\s+suspensa[\\s\\S]*?([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Pattern DEPOSITOS_JUDICIAIS_PATTERN = Pattern.compile(
            "(?i)dep.sitos\\s+judiciais\\s+do\\s+imposto[\\s\\S]*?([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Pattern IMPOSTO_DIFERIDO_GANHOS_CAPITAL_PATTERN = Pattern.compile(
            "(?i)imposto\\s+diferido\\s+dos\\s+ganhos\\s+de\\s+capital[\\s\\S]*?([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Pattern DOACOES_PARTIDOS_POLITICOS_PATTERN = Pattern.compile(
            "(?i)doa..es\\s+a\\s+partidos\\s+pol.ticos[\\s\\S]*?([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    // ==========================================
    // PADRÕES — FONTES PAGADORAS (RENDIMENTOS PJ PELO TITULAR)
    // ==========================================

    /** Identifica páginas de "RENDIMENTOS TRIBUTÁVEIS RECEBIDOS DE PESSOA JURÍDICA PELO TITULAR". */
    private static final Pattern FONTE_PAGADORA_PAGE_PATTERN = Pattern.compile(
            "RENDIMENTOS\\s+TRIBUT.VEIS\\s+RECEBIDOS\\s+DE\\s+PESSOA\\s+JUR.DICA\\s+PELO\\s+TITULAR",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    /** Nome da fonte pagadora — linha logo após o label "NOME DA FONTE PAGADORA". */
    private static final Pattern FONTE_PAGADORA_NOME_PATTERN = Pattern.compile(
            "(?i)NOME\\s+DA\\s+FONTE\\s+PAGADORA[\\s:]*([A-Z\\u00C0-\\u00FF][^\\n\\r]{2,80})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    /** CNPJ ou CPF da fonte pagadora. */
    private static final Pattern FONTE_PAGADORA_CNPJ_PATTERN = Pattern.compile(
            "(?i)CNPJ/CPF[:\\s]*([\\d]{2}\\.[\\d]{3}\\.[\\d]{3}/[\\d]{4}-[\\d]{2}|[\\d]{3}\\.[\\d]{3}\\.[\\d]{3}-[\\d]{2})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    /** Contribuição previdência oficial (INSS / FUNCEF) na página de rendimentos PJ. */
    private static final Pattern FONTE_PAGADORA_CONTRIB_PREV_PATTERN = Pattern.compile(
            "(?i)CONTR\\.?\\s+PREVID\\.?(?:\\s+OFICIAL)?[^\\d]*([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    /** Rendimento tributável na página de rendimentos PJ. */
    private static final Pattern FONTE_PAGADORA_RENDIMENTO_PATTERN = Pattern.compile(
            "(?i)RENDIMENTO\\s+TRIBUT.VEL[^\\d]*([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    /** Imposto retido na fonte na página de rendimentos PJ. */
    private static final Pattern FONTE_PAGADORA_IRRF_PATTERN = Pattern.compile(
            "(?i)IMPOSTO\\s+RETIDO\\s+NA\\s+FONTE[^\\d]*([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    // Linha de pagamento multilinha: código, nome, CNPJ/CPF, [NIT opcional], valor pago, [parcNaoDedutivel]
    private static final Pattern PAGAMENTO_ENTRY_PATTERN = Pattern.compile(
            "(?m)^\\s*(\\d{1,3})\\s*\\n([^\\n]{3,80})\\n([\\d]{2,3}\\.[\\d]{3}\\.[\\d]{3}[/-][\\d]{4}-[\\d]{2}|[\\d]{3}\\.[\\d]{3}\\.[\\d]{3}-[\\d]{2})\\s*\\n" +
            "(?:([\\d]{3}\\.[\\d]{5}\\.[\\d]{2}-[\\d]|\\d{11})\\s*\\n)?" +
            "([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})(?:\\n([\\d]{1,3}(?:[.]\\d{3})*,\\d{2}))?",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.MULTILINE);

    /** Doação ECA inline: "DF - BRASILIA 15.558.339/0001-85 1.198,00Municipal" */
    private static final Pattern ECA_DIRETA_INLINE_PATTERN = Pattern.compile(
            "(?m)^\\s*(.+?)\\s+" +
            "([\\d]{2,3}\\.[\\d]{3}\\.[\\d]{3}/[\\d]{4}-[\\d]{2})\\s+" +
            "([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})\\s*" +
            "([A-Za-zÀ-ú\\-]+)?\\s*$",
            Pattern.UNICODE_CASE | Pattern.MULTILINE);

    /** Fallback sem âncora de linha (iText pode concatenar "546,94Municipal"). */
    private static final Pattern ECA_DIRETA_LOOSE_PATTERN = Pattern.compile(
            "([A-Z]{2}\\s*-\\s*[^\\d\\n]{3,40}?)\\s+" +
            "([\\d]{2,3}\\.[\\d]{3}\\.[\\d]{3}/[\\d]{4}-[\\d]{2})\\s+" +
            "([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})\\s*" +
            "(Municipal|Estadual|Federal|Distrital)?",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final String CODIGO_DOACAO_ECA = "40";
    private static final String CODIGO_DOACAO_IDOSO = "43";

    private static final String[] DOACAO_DIRETA_END_MARKERS = {
            "RESUMO", "DECLARACAO DE BENS", "DECLARAÇÃO DE BENS",
            "DOAÇÕES A PARTIDOS", "DOACOES A PARTIDOS",
            "DOAÇÕES DIRETAMENTE NA DECLARAÇÃO", "DOACOES DIRETAMENTE NA DECLARACAO"
    };

    // Linha inline (SERPRO): "50 NOME CPF/CNPJ [NIT] VALOR [PARC]"
    private static final Pattern PAGAMENTO_INLINE_PATTERN = Pattern.compile(
            "(?m)^\\s*(\\d{1,3})\\s+(.+?)\\s+" +
            "([\\d]{2,3}\\.[\\d]{3}\\.[\\d]{3}/[\\d]{4}-[\\d]{2}|[\\d]{3}\\.[\\d]{3}\\.[\\d]{3}-[\\d]{2})\\s+" +
            "(?:([\\d]{3}\\.[\\d]{5}\\.[\\d]{2}-[\\d]|\\d{11})\\s+)?" +
            "([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})\\s*" +
            "([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})?\\s*$",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.MULTILINE);

    @Override
    public Mono<IncomeTaxDeclarationService.IncomeTaxInfo> extractIncomeTaxInfo(InputStream inputStream) {
        log.info("🚀 Iniciando extração de IR com iText 8");

        return Mono.fromCallable(() -> {
            byte[] pdfBytes = inputStream.readAllBytes();
            inputStream.close();
            return pdfBytes;
        })
                .subscribeOn(Schedulers.boundedElastic())
                .flatMap(pdfBytes -> extractAllPagesText(new ByteArrayInputStream(pdfBytes))
                        .flatMap(allPagesRaw -> {
                            var vigenteOpt = IrpfEntregaVigenteSelector.selecionarVigente(allPagesRaw);
                            int identPage;
                            int resumoPage;
                            String allPagesText;
                            if (vigenteOpt.isPresent()) {
                                var vigente = vigenteOpt.get();
                                identPage = vigente.identPage();
                                resumoPage = vigente.resumoPage() != null
                                        ? vigente.resumoPage()
                                        : vigente.endPage();
                                allPagesText = vigente.text();
                                log.info(
                                        "📄 Entrega vigente: tipo={}, data={}, páginas {}-{}, RESUMO={}, ident={}",
                                        vigente.tipoDeclaracao(), vigente.dataEntrega(),
                                        vigente.startPage(), vigente.endPage(),
                                        resumoPage, identPage);
                            } else {
                                // Fallback legado: último RESUMO / última IDENTIFICAÇÃO
                                return Mono.zip(
                                        findLastPageContaining(new ByteArrayInputStream(pdfBytes), "RESUMO"),
                                        findLastPaginaIdentificacaoContribuinte(
                                                new ByteArrayInputStream(pdfBytes)).onErrorReturn(1))
                                        .flatMap(tuple -> {
                                            int r = tuple.getT1();
                                            int id = tuple.getT2() != null && tuple.getT2() > 0
                                                    ? tuple.getT2() : 1;
                                            String cropped = IrpfEntregaVigenteSelector
                                                    .recortarDeclaracaoVigente(allPagesRaw);
                                            log.info("📄 Página RESUMO vigente (fallback): {}, identificação: {}",
                                                    r, id);
                                            return Mono.zip(
                                                    extractRawTextFromPage(
                                                            new ByteArrayInputStream(pdfBytes), id),
                                                    extractRawTextFromPage(
                                                            new ByteArrayInputStream(pdfBytes), r))
                                                    .map(pages -> parseIncomeTaxInfo(
                                                            pages.getT1(), pages.getT2(), cropped));
                                        });
                            }

                            final int identFinal = identPage;
                            final int resumoFinal = resumoPage;
                            final String croppedFinal = allPagesText;
                            return Mono.zip(
                                    extractRawTextFromPage(new ByteArrayInputStream(pdfBytes), identFinal),
                                    extractRawTextFromPage(new ByteArrayInputStream(pdfBytes), resumoFinal))
                                    .map(pages -> parseIncomeTaxInfo(
                                            pages.getT1(), pages.getT2(), croppedFinal));
                        }))
                .doOnSuccess(info -> log.info("✅ Extração concluída com sucesso"))
                .doOnError(e -> log.error("❌ Erro na extração: {}", e.getMessage(), e));
    }

    /**
     * Extrai texto de todas as páginas do PDF concatenadas.
     */
    private Mono<String> extractAllPagesText(InputStream inputStream) {
        return Mono.fromCallable(() -> {
            StringBuilder sb = new StringBuilder();
            try (PdfReader reader = new PdfReader(inputStream);
                    PdfDocument pdfDoc = new PdfDocument(reader)) {
                int totalPages = pdfDoc.getNumberOfPages();
                for (int i = 1; i <= totalPages; i++) {
                    LocationTextExtractionStrategy strategy = new LocationTextExtractionStrategy();
                    String pageText = PdfTextExtractor.getTextFromPage(pdfDoc.getPage(i), strategy);
                    sb.append("=== PAGINA ").append(i).append(" ===\n");
                    sb.append(pageText).append("\n");
                }
            }
            return sb.toString();
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @Override
    public Mono<String> extractRawText(InputStream inputStream) {
        return Mono.fromCallable(() -> {
            StringBuilder fullText = new StringBuilder();

            try (PdfReader reader = new PdfReader(inputStream);
                    PdfDocument pdfDoc = new PdfDocument(reader)) {

                int totalPages = pdfDoc.getNumberOfPages();
                log.info("📄 PDF tem {} páginas", totalPages);

                for (int i = 1; i <= totalPages; i++) {
                    LocationTextExtractionStrategy strategy = new LocationTextExtractionStrategy();
                    String pageText = PdfTextExtractor.getTextFromPage(pdfDoc.getPage(i), strategy);
                    fullText.append("=== PÁGINA ").append(i).append(" ===\n");
                    fullText.append(pageText).append("\n\n");
                }
            }

            return fullText.toString();
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @Override
    public Mono<String> extractRawTextFromPage(InputStream inputStream, int pageNumber) {
        return Mono.fromCallable(() -> {
            try (PdfReader reader = new PdfReader(inputStream);
                    PdfDocument pdfDoc = new PdfDocument(reader)) {

                if (pageNumber < 1 || pageNumber > pdfDoc.getNumberOfPages()) {
                    throw new IllegalArgumentException(
                            "Página " + pageNumber + " inválida. PDF tem " + pdfDoc.getNumberOfPages() + " páginas.");
                }

                LocationTextExtractionStrategy strategy = new LocationTextExtractionStrategy();
                return PdfTextExtractor.getTextFromPage(pdfDoc.getPage(pageNumber), strategy);
            }
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @Override
    public Mono<Integer> findResumoPage(InputStream inputStream) {
        return findLastPageContaining(inputStream, "RESUMO");
    }

    /**
     * Última página que contém o marcador (PDF com original + retificadora concatenados).
     */
    private Mono<Integer> findLastPageContaining(InputStream inputStream, String marker) {
        return Mono.fromCallable(() -> {
            try (PdfReader reader = new PdfReader(inputStream);
                    PdfDocument pdfDoc = new PdfDocument(reader)) {

                int totalPages = pdfDoc.getNumberOfPages();
                int last = -1;
                String needle = marker.toUpperCase();

                for (int i = 1; i <= totalPages; i++) {
                    LocationTextExtractionStrategy strategy = new LocationTextExtractionStrategy();
                    String pageText = PdfTextExtractor.getTextFromPage(pdfDoc.getPage(i), strategy);

                    if (pageText != null && pageText.toUpperCase().contains(needle)) {
                        last = i;
                    }
                }

                if (last < 1) {
                    throw new IllegalArgumentException("Página com '" + marker + "' não encontrada no PDF");
                }
                log.debug("🔍 '{}' vigente na página {}", marker, last);
                return last;
            }
        }).subscribeOn(Schedulers.boundedElastic());
    }

    private Mono<Integer> findLastPaginaIdentificacaoContribuinte(InputStream inputStream) {
        return Mono.fromCallable(() -> {
            try (PdfReader reader = new PdfReader(inputStream);
                    PdfDocument pdfDoc = new PdfDocument(reader)) {

                int totalPages = pdfDoc.getNumberOfPages();
                int last = -1;

                for (int i = 1; i <= totalPages; i++) {
                    LocationTextExtractionStrategy strategy = new LocationTextExtractionStrategy();
                    String pageText = PdfTextExtractor.getTextFromPage(pdfDoc.getPage(i), strategy);
                    if (contemIdentificacaoContribuinte(pageText)) {
                        last = i;
                    }
                }

                if (last < 1) {
                    throw new IllegalArgumentException("Página de identificação do contribuinte não encontrada no PDF");
                }
                return last;
            }
        }).subscribeOn(Schedulers.boundedElastic());
    }

    private static boolean contemIdentificacaoContribuinte(String text) {
        if (text == null) {
            return false;
        }
        String upper = text.toUpperCase();
        return upper.contains("IDENTIFICAÇÃO DO CONTRIBUINTE")
                || upper.contains("IDENTIFICACAO DO CONTRIBUINTE");
    }

    /**
     * PDFs da e-CAC às vezes concatenam Original e Retificadora (qualquer ordem/tamanho).
     * Mantém só o bloco da entrega vigente (Retificadora → data mais recente → último).
     */
    static String recortarUltimaDeclaracao(String allPagesText) {
        return IrpfEntregaVigenteSelector.recortarDeclaracaoVigente(allPagesText);
    }

    /**
     * Mesmo parsing de {@link #extractIncomeTaxInfo(InputStream)} a partir dos textos já extraídos
     * (página de identificação, RESUMO vigente e todas as páginas com marcadores {@code === PAGINA n ===}).
     */
    IncomeTaxDeclarationService.IncomeTaxInfo parseFromPageTexts(
            String identPageText, String resumoPageText, String allPagesText) {
        return parseIncomeTaxInfo(identPageText, resumoPageText, recortarUltimaDeclaracao(allPagesText));
    }

    /**
     * Faz o parsing das informações de IR a partir do texto extraído.
     */
    private IncomeTaxDeclarationService.IncomeTaxInfo parseIncomeTaxInfo(String primeiraPageText,
            String resumoPageText, String allPagesText) {
        primeiraPageText = normalizarValoresAmericanos(primeiraPageText);
        resumoPageText = normalizarValoresAmericanos(resumoPageText);
        allPagesText = normalizarValoresAmericanos(allPagesText);
        String combinedText = primeiraPageText + "\n" + resumoPageText;

        // Dados Básicos
        String nome = extractString(combinedText, NOME_PATTERN);
        String cpf = extractString(combinedText, CPF_PATTERN);
        String anoCalendario = extractString(resumoPageText, ANO_CALENDARIO_PATTERN);
        if (anoCalendario == null) {
            anoCalendario = extractString(primeiraPageText, ANO_CALENDARIO_PATTERN);
        }
        String exercicio = extractString(resumoPageText, EXERCICIO_PATTERN);
        if (exercicio == null) {
            exercicio = extractString(primeiraPageText, EXERCICIO_PATTERN);
        }

        log.info("📌 Dados Básicos - Nome: {}, CPF: {}, Exercício: {}, Ano-Calendário: {}",
                nome, cpf, exercicio, anoCalendario);

        // IMPOSTO DEVIDO
        BigDecimal baseCalculoImposto = extractValorMonetario(resumoPageText, BASE_CALCULO_IMPOSTO_PATTERN);
        BigDecimal impostoDevido = extractValorMonetario(resumoPageText, IMPOSTO_DEVIDO_PATTERN);
        BigDecimal deducaoIncentivo = extractValorMonetario(resumoPageText, DEDUCAO_INCENTIVO_PATTERN);
        BigDecimal impostoDevidoI = extractImpostoDevidoI(resumoPageText);
        BigDecimal contribuicaoPrevEmpregadorDomestico = extractValorMonetario(resumoPageText,
                CONTRIBUICAO_PREV_EMPREGADOR_DOMESTICO_PATTERN);
        BigDecimal impostoDevidoII = extractValorMonetario(resumoPageText, IMPOSTO_DEVIDO_II_PATTERN);
        BigDecimal impostoDevidoRRA = extractValorMonetario(resumoPageText, IMPOSTO_DEVIDO_RRA_PATTERN);
        BigDecimal impostoDevidoLei14754 = extractValorMonetario(resumoPageText, IMPOSTO_DEVIDO_LEI_14754_PATTERN);
        BigDecimal totalImpostoDevido = extractValorMonetario(resumoPageText, TOTAL_IMPOSTO_DEVIDO_PATTERN);
        BigDecimal saldoImpostoPagar = extractValorMonetario(resumoPageText, SALDO_IMPOSTO_PAGAR_PATTERN);

        impostoDevidoII = sanitizarImpostoDevidoII(
                impostoDevidoII, impostoDevidoI, contribuicaoPrevEmpregadorDomestico);

        // Fallback: usar Total se Imposto Devido simples não foi encontrado
        if ((impostoDevido == null || impostoDevido.compareTo(BigDecimal.ZERO) == 0) && totalImpostoDevido != null) {
            log.info("⚠️ Usando 'Total do imposto devido' como fallback para 'Imposto devido': {}", totalImpostoDevido);
            impostoDevido = totalImpostoDevido;
        }

        log.info("💰 IMPOSTO DEVIDO - Base: {}, Devido: {}, Saldo a Pagar: {}",
                baseCalculoImposto, impostoDevido, saldoImpostoPagar);

        // Rendimentos e Deduções Gerais
        // Tentar primeiro o padrão específico para TOTAL na seção RENDIMENTOS
        // TRIBUTÁVEIS
        BigDecimal rendimentosTributaveis = extractValorMonetario(resumoPageText,
                RENDIMENTOS_TRIBUTAVEIS_TOTAL_PATTERN);
        if (rendimentosTributaveis == null) {
            // Fallback: padrão mais simples
            rendimentosTributaveis = extractValorMonetario(resumoPageText, RENDIMENTOS_TRIBUTAVEIS_PATTERN);
        }

        BigDecimal deducoes = extractValorMonetario(resumoPageText, DEDUCOES_TOTAL_PATTERN);
        BigDecimal impostoRetidoFonteTitular = extractValorMonetario(resumoPageText,
                IMPOSTO_RETIDO_FONTE_TITULAR_PATTERN);
        BigDecimal impostoPagoTotal = extractValorMonetario(resumoPageText, IMPOSTO_PAGO_TOTAL_PATTERN);
        BigDecimal impostoRestituir = extractValorMonetario(resumoPageText, IMPOSTO_RESTITUIR_PATTERN);

        log.info("📊 Rendimentos/Deduções - Rendimentos: {}, Deduções: {}, Restituir: {}",
                rendimentosTributaveis, deducoes, impostoRestituir);

        // DEDUÇÕES Individuais
        BigDecimal deducoesContribPrevOficial = extractValorMonetario(resumoPageText,
                DEDUCOES_CONTRIB_PREV_OFICIAL_PATTERN);
        BigDecimal deducoesContribPrevRRA = extractValorMonetario(resumoPageText, DEDUCOES_CONTRIB_PREV_RRA_PATTERN);
        BigDecimal deducoesContribPrevCompl = extractValorMonetario(resumoPageText,
                DEDUCOES_CONTRIB_PREV_COMPL_ACIMA_LIMITE_PATTERN);
        if (deducoesContribPrevCompl == null) {
            deducoesContribPrevCompl = extractValorMonetario(resumoPageText,
                    DEDUCOES_CONTRIB_PREV_COMPL_PATTERN);
        }
        BigDecimal deducoesDependentes = extractValorMonetario(resumoPageText, DEDUCOES_DEPENDENTES_PATTERN);
        boolean dependentesSemInformacoes = secaoSemInformacoes(primeiraPageText, "DEPENDENTES")
                || secaoSemInformacoes(allPagesText, "DEPENDENTES");
        BigDecimal totalDeducaoDependentes = dependentesSemInformacoes
                ? BigDecimal.ZERO
                : extractTotalDeducaoDependentes(primeiraPageText);
        if (!dependentesSemInformacoes
                && nvlBigDecimal(totalDeducaoDependentes).compareTo(BigDecimal.ZERO) == 0) {
            totalDeducaoDependentes = extractTotalDeducaoDependentes(allPagesText);
        }
        if (dependentesSemInformacoes) {
            if (nvlBigDecimal(deducoesDependentes).compareTo(BigDecimal.ZERO) > 0) {
                log.warn("⚠️ Dedução de dependentes descartada (seção Sem Informações): era {}",
                        deducoesDependentes);
            }
            deducoesDependentes = BigDecimal.ZERO;
            totalDeducaoDependentes = BigDecimal.ZERO;
        } else if (nvlBigDecimal(deducoesDependentes).compareTo(BigDecimal.ZERO) == 0
                && nvlBigDecimal(totalDeducaoDependentes).compareTo(BigDecimal.ZERO) > 0) {
            log.info("✅ Dedução de dependentes do RESUMO substituída pelo total da página 1: {}",
                    totalDeducaoDependentes);
            deducoesDependentes = totalDeducaoDependentes;
        }
        if (nvlBigDecimal(deducoesDependentes).compareTo(BigDecimal.ZERO) > 0
                && rendimentosTributaveis != null
                && deducoesDependentes.compareTo(rendimentosTributaveis) == 0) {
            log.warn("⚠️ Dedução de dependentes descartada (igual aos rendimentos): {}", deducoesDependentes);
            deducoesDependentes = BigDecimal.ZERO;
            if (nvlBigDecimal(totalDeducaoDependentes).compareTo(rendimentosTributaveis) == 0) {
                totalDeducaoDependentes = BigDecimal.ZERO;
            }
        }
        BigDecimal deducoesInstrucao = extractValorMonetario(resumoPageText, DEDUCOES_INSTRUCAO_PATTERN);
        BigDecimal deducoesMedicas = extractValorMonetario(resumoPageText, DEDUCOES_MEDICAS_PATTERN);
        BigDecimal deducoesPensaoJudicial = extractValorMonetario(resumoPageText, DEDUCOES_PENSAO_JUDICIAL_PATTERN);
        BigDecimal deducoesPensaoEscritura = extractValorMonetario(resumoPageText, DEDUCOES_PENSAO_ESCRITURA_PATTERN);
        BigDecimal deducoesPensaoRRA = extractValorMonetario(resumoPageText, DEDUCOES_PENSAO_RRA_PATTERN);
        BigDecimal deducoesLivroCaixa = extractValorMonetario(resumoPageText, DEDUCOES_LIVRO_CAIXA_PATTERN);

        log.info("📋 DEDUÇÕES - PrevOficial: {}, Médicas: {}, Instrução: {}",
                deducoesContribPrevOficial, deducoesMedicas, deducoesInstrucao);

        // IMPOSTO PAGO Individuais
        BigDecimal impostoRetidoFonteDependentes = extractValorMonetario(resumoPageText,
                IMPOSTO_RETIDO_FONTE_DEPENDENTES_PATTERN);
        BigDecimal carneLeaoTitular = extractValorMonetario(resumoPageText, CARNE_LEAO_TITULAR_PATTERN);
        BigDecimal carneLeaoDependentes = extractValorMonetario(resumoPageText, CARNE_LEAO_DEPENDENTES_PATTERN);
        BigDecimal impostoComplementar = extractValorMonetario(resumoPageText, IMPOSTO_COMPLEMENTAR_PATTERN);
        BigDecimal impostoPagoExterior = extractValorMonetario(resumoPageText, IMPOSTO_PAGO_EXTERIOR_PATTERN);
        BigDecimal impostoRetidoFonteLei11033 = extractValorMonetario(resumoPageText,
                IMPOSTO_RETIDO_FONTE_LEI_11033_PATTERN);
        BigDecimal impostoRetidoRRA = extractValorMonetario(resumoPageText, IMPOSTO_RETIDO_RRA_PATTERN);

        // Campos 2017+ — desconto simplificado é corrigido após rendimentos (ver abaixo)
        BigDecimal descontoSimplificado = null;
        BigDecimal aliquotaEfetiva = extractValorMonetario(resumoPageText, ALIQUOTA_EFETIVA_PATTERN);

        log.info("🔢 Campos 2017+ - Alíquota Efetiva: {}", aliquotaEfetiva);

        // ==========================================
        // NOVOS CAMPOS
        // ==========================================

        // Tipo de tributação (SIMPLIFICADO ou COMPLETO)
        String tipoTributacao;
        if (TIPO_TRIBUTACAO_SIMPLIFICADO_PATTERN.matcher(resumoPageText).find()) {
            tipoTributacao = "SIMPLIFICADO";
        } else if (TIPO_TRIBUTACAO_COMPLETO_PATTERN.matcher(resumoPageText).find()) {
            tipoTributacao = "COMPLETO";
        } else {
            // Fallback: presença do bloco simplificado no RESUMO
            tipoTributacao = resumoPageText.toUpperCase().contains("DESCONTO SIMPLIFICADO")
                    ? "SIMPLIFICADO" : "COMPLETO";
        }
        log.info("📋 Tipo de tributação: {}", tipoTributacao);

        // Identificação adicional
        String dataNascimento = extractString(primeiraPageText, DATA_NASCIMENTO_PATTERN);
        String tituloEleitoral = extractString(primeiraPageText, TITULO_ELEITORAL_PATTERN);
        String tipoDeclaracao = extractString(primeiraPageText, TIPO_DECLARACAO_PATTERN);
        if (tipoDeclaracao != null) tipoDeclaracao = tipoDeclaracao.trim();
        String dataEntrega = extractString(allPagesText, DATA_ENTREGA_PATTERN);
        log.info("📋 Identificação - Nascimento: {}, Título: {}, Tipo Declaração: {}, Entrega: {}",
                dataNascimento, tituloEleitoral, tipoDeclaracao, dataEntrega);

        // Evolução patrimonial — dois pares de valores (anterior e atual)
        BigDecimal bensAnterior = null;
        BigDecimal bensAtual = null;
        BigDecimal dividasAnterior = null;
        BigDecimal dividasAtual = null;

        // Tentativa 1: regex com label + valor inline / próxima linha
        Matcher bensMatcher = BENS_DIREITOS_PATTERN.matcher(resumoPageText);
        if (bensMatcher.find()) {
            bensAnterior = parseMonetaryString(bensMatcher.group(1));
            if (bensMatcher.find()) {
                bensAtual = parseMonetaryString(bensMatcher.group(1));
            }
        }
        Matcher dividasMatcher = DIVIDAS_ONUS_PATTERN.matcher(resumoPageText);
        if (dividasMatcher.find()) {
            dividasAnterior = parseMonetaryString(dividasMatcher.group(1));
            if (dividasMatcher.find()) {
                dividasAtual = parseMonetaryString(dividasMatcher.group(1));
            }
        }
        // Tentativa 2: extração posicional — procura secção EVOLUÇÃO PATRIMONIAL e coleta 4 valores
        if (bensAnterior == null) {
            List<BigDecimal> patrimonioVals = extractPatrimonioPositional(resumoPageText);
            if (patrimonioVals.size() >= 1) bensAnterior    = patrimonioVals.get(0);
            if (patrimonioVals.size() >= 2) bensAtual       = patrimonioVals.get(1);
            if (patrimonioVals.size() >= 3) dividasAnterior = patrimonioVals.get(2);
            if (patrimonioVals.size() >= 4) dividasAtual    = patrimonioVals.get(3);
        }
        log.info("🏠 Evolução Patrimonial - Bens ant: {}, Bens atu: {}, Dívidas ant: {}, Dívidas atu: {}",
                bensAnterior, bensAtual, dividasAnterior, dividasAtual);

        // Outras informações do RESUMO
        BigDecimal rendimentosIsentos = extractValorMonetario(resumoPageText, RENDIMENTOS_ISENTOS_PATTERN);
        BigDecimal rendimentosTributacaoExclusiva = extractValorMonetario(resumoPageText, RENDIMENTOS_TRIB_EXCLUSIVA_PATTERN);
        log.info("📊 Outras informações - Rendimentos isentos: {}, Tributação exclusiva: {}",
                rendimentosIsentos, rendimentosTributacaoExclusiva);

        // ==========================================
        // LINHAS INDIVIDUAIS DE RENDIMENTOS TRIBUTÁVEIS
        // ==========================================
        BigDecimal rendimentosTributaveisTitularPJ = extractValorMonetario(resumoPageText, REND_PJ_TITULAR_PATTERN);
        BigDecimal rendimentosTributaveisDependentesPJ = extractValorMonetario(resumoPageText, REND_PJ_DEPENDENTES_PATTERN);
        BigDecimal rendimentosTributaveisTitularPF = extractValorMonetario(resumoPageText, REND_PF_TITULAR_PATTERN);
        BigDecimal rendimentosTributaveisDependentesPF = extractValorMonetario(resumoPageText, REND_PF_DEPENDENTES_PATTERN);
        BigDecimal resultadoAtividadeRural = extractValorMonetario(resumoPageText, RESULTADO_ATIVIDADE_RURAL_PATTERN);
        BigDecimal rendimentosAcumuladosTitular = extractValorMonetario(resumoPageText, REND_ACUMULADOS_TITULAR_PATTERN);
        BigDecimal rendimentosAcumuladosDependentes = extractValorMonetario(resumoPageText, REND_ACUMULADOS_DEPENDENTES_PATTERN);
        log.info("📊 Rendimentos individuais (regex) - PJ Titular: {}, PJ Dep: {}, PF Titular: {}, PF Dep: {}, Rural: {}, Acum.Tit: {}, Acum.Dep: {}",
                rendimentosTributaveisTitularPJ, rendimentosTributaveisDependentesPJ,
                rendimentosTributaveisTitularPF, rendimentosTributaveisDependentesPF,
                resultadoAtividadeRural, rendimentosAcumuladosTitular, rendimentosAcumuladosDependentes);

        // ==========================================
        // CORREÇÃO POSICIONAL — RENDIMENTOS TRIBUTÁVEIS (RESUMO)
        //
        // Em layouts como exercício 2018 / AC 2017, o iText emite TODOS os
        // rótulos agrupados e só depois TODOS os valores em sequência. Os regex
        // "preguiçosos" por rótulo acabam casando o mesmo primeiro valor para
        // todas as sub-linhas (e o TOTAL também é capturado errado). Aqui
        // remapeamos os valores por POSIÇÃO e só sobrescrevemos quando a soma das
        // 7 linhas confere com o TOTAL, garantindo robustez para ambos layouts.
        // ==========================================
        RendimentosTributaveisBreakdown rtBreakdown = extractRendimentosTributaveisBreakdown(resumoPageText);
        if (rtBreakdown != null) {
            rendimentosTributaveis = rtBreakdown.total;
            rendimentosTributaveisTitularPJ = rtBreakdown.titularPJ;
            rendimentosTributaveisDependentesPJ = rtBreakdown.dependentesPJ;
            rendimentosTributaveisTitularPF = rtBreakdown.titularPF;
            rendimentosTributaveisDependentesPF = rtBreakdown.dependentesPF;
            rendimentosAcumuladosTitular = rtBreakdown.acumuladosTitular;
            rendimentosAcumuladosDependentes = rtBreakdown.acumuladosDependentes;
            resultadoAtividadeRural = rtBreakdown.atividadeRural;
            log.info("✅ Rendimentos tributáveis remapeados por POSIÇÃO - Total: {}, PJ Tit: {}, PJ Dep: {}, PF Tit: {}, PF Dep: {}, Acum.Tit: {}, Acum.Dep: {}, Rural: {}",
                    rendimentosTributaveis, rendimentosTributaveisTitularPJ, rendimentosTributaveisDependentesPJ,
                    rendimentosTributaveisTitularPF, rendimentosTributaveisDependentesPF,
                    rendimentosAcumuladosTitular, rendimentosAcumuladosDependentes, resultadoAtividadeRural);
        }
        // Fallback quando o breakdown falha: total = PJ (regex) mas PF/aluguéis nas linhas.
        BigDecimal totalReconciliado = IncomeTaxRendimentosReconciler.reconciliarTotal(
                rendimentosTributaveis,
                rendimentosTributaveisTitularPJ, rendimentosTributaveisDependentesPJ,
                rendimentosTributaveisTitularPF, rendimentosTributaveisDependentesPF,
                rendimentosAcumuladosTitular, rendimentosAcumuladosDependentes,
                resultadoAtividadeRural);
        if (totalReconciliado != null
                && (rendimentosTributaveis == null
                        || !IncomeTaxRendimentosReconciler.withinTolerance(
                                rendimentosTributaveis, totalReconciliado))) {
            log.warn("⚠️ Total de rendimentos reconciliado pela soma das linhas: {} → {}",
                    rendimentosTributaveis, totalReconciliado);
            rendimentosTributaveis = totalReconciliado;
        }

        // Desconto simplificado — só declaração Simplificada (regex simples captura o cabeçalho)
        if ("SIMPLIFICADO".equals(tipoTributacao)) {
            descontoSimplificado = extractDescontoSimplificadoResumo(
                    resumoPageText, rendimentosTributaveis, baseCalculoImposto);
        }
        log.info("🔢 Desconto Simplificado (corrigido): {}", descontoSimplificado);

        // Total deduções — regex pode capturar cabeçalho "DEDUÇÕES LEGAIS" + total de rendimentos
        deducoes = corrigirDeducoesTotalResumo(
                resumoPageText, deducoes, rendimentosTributaveis, baseCalculoImposto,
                deducoesContribPrevOficial, deducoesContribPrevRRA, deducoesContribPrevCompl,
                deducoesDependentes, deducoesInstrucao, deducoesMedicas,
                deducoesPensaoJudicial, deducoesPensaoEscritura, deducoesPensaoRRA, deducoesLivroCaixa);
        log.info("🔢 Total deduções (corrigido): {}", deducoes);

        // Colunas do RESUMO intercaladas: o valor de "Imposto a restituir" cola em
        // "Imposto devido" e em "Imposto devido I" (Eurípedes 2018: 3.746,44).
        // Com o Imposto devido igual ao restituir, a correção abaixo não alinha o I ao total.
        if (valorCopiadoDoImpostoARestituir(impostoDevido, impostoRestituir, totalImpostoDevido)) {
            log.warn("⚠️ Imposto devido descartado (valor do Imposto a restituir {}): usando total {}",
                    impostoRestituir, totalImpostoDevido);
            impostoDevido = totalImpostoDevido;
        }
        if (valorCopiadoDoImpostoARestituir(impostoDevidoI, impostoRestituir, totalImpostoDevido)) {
            log.warn("⚠️ Imposto devido I descartado (valor do Imposto a restituir {}): será alinhado ao total",
                    impostoRestituir);
            impostoDevidoI = null;
        }

        CamposImpostoDevidoCorrigidos impostoDevidoCorrigido = corrigirCamposImpostoDevidoResumo(
                resumoPageText, tipoTributacao, baseCalculoImposto, impostoDevido, deducaoIncentivo,
                impostoDevidoI, impostoDevidoRRA, impostoDevidoLei14754,
                contribuicaoPrevEmpregadorDomestico, impostoDevidoII,
                saldoImpostoPagar, totalImpostoDevido, rendimentosTributaveis, deducoes, descontoSimplificado);
        baseCalculoImposto = impostoDevidoCorrigido.baseCalculoImposto();
        deducaoIncentivo = impostoDevidoCorrigido.deducaoIncentivo();
        impostoDevidoI = impostoDevidoCorrigido.impostoDevidoI();
        saldoImpostoPagar = impostoDevidoCorrigido.saldoImpostoPagar();
        log.info("💰 IMPOSTO DEVIDO (corrigido) - Base: {}, Dedução incentivo: {}, Devido I: {}, Saldo: {}",
                baseCalculoImposto, deducaoIncentivo, impostoDevidoI, saldoImpostoPagar);

        // ==========================================
        // OUTRAS INFORMAÇÕES
        // ==========================================
        BigDecimal impostoPagoGanhosCapital = extractValorMonetario(resumoPageText, IMPOSTO_PAGO_GANHOS_CAPITAL_PATTERN);
        BigDecimal impostoDevidoGanhosCapital = extractValorMonetario(resumoPageText, IMPOSTO_DEVIDO_GANHOS_CAPITAL_PATTERN);
        BigDecimal impostoDevidoGanhosCapitalMoedaEstrangeira = extractValorMonetario(resumoPageText, IMPOSTO_DEVIDO_GANHOS_CAPITAL_MOEDA_PATTERN);
        BigDecimal impostoPagoGanhosCapitalMoedaEstrangeira = extractValorMonetario(resumoPageText, IMPOSTO_PAGO_GANHOS_CAPITAL_MOEDA_PATTERN);
        BigDecimal impostoPagoRendaVariavel = extractValorMonetario(resumoPageText, IMPOSTO_PAGO_RENDA_VARIAVEL_PATTERN);
        BigDecimal impostoDevidoGanhosLiquidosRendaVariavel = extractValorMonetario(resumoPageText, IMPOSTO_DEVIDO_GANHOS_LIQUIDOS_RV_PATTERN);
        BigDecimal impostoAPagarGanhosCapitalMoedaEstrangeira = extractValorMonetario(resumoPageText, IMPOSTO_PAGAR_GANHO_CAPITAL_MOEDA_ESPECIE_PATTERN);
        BigDecimal rendimentosTributaveisExigSuspensa = extractValorMonetario(resumoPageText, REND_TRIBUTAVEIS_EXIG_SUSPENSA_PATTERN);
        BigDecimal depositosJudiciais = extractValorMonetario(resumoPageText, DEPOSITOS_JUDICIAIS_PATTERN);
        BigDecimal impostoDiferidoGanhosCapital = extractValorMonetario(resumoPageText, IMPOSTO_DIFERIDO_GANHOS_CAPITAL_PATTERN);
        BigDecimal doacoesPartidosPoliticos = extractValorMonetario(resumoPageText, DOACOES_PARTIDOS_POLITICOS_PATTERN);
        log.info("📋 Outras informações - PagoGC: {}, DevidoGC: {}, PagoRV: {}, ExigSuspensa: {}, DepJudiciais: {}, DifGC: {}",
                impostoPagoGanhosCapital, impostoDevidoGanhosCapital, impostoPagoRendaVariavel,
                rendimentosTributaveisExigSuspensa, depositosJudiciais, impostoDiferidoGanhosCapital);

        // Pagamentos efetuados — extrair da seção PAGAMENTOS EFETUADOS em todas as páginas
        List<PagamentoEfetuado> pagamentosEfetuados = extractPagamentosEfetuados(allPagesText);
        log.info("💳 Pagamentos efetuados: {} encontrados", pagamentosEfetuados.size());

        // Doações efetuadas — extrair da seção DOAÇÕES EFETUADAS em todas as páginas
        List<DoacaoEfetuada> doacoesEfetuadas = extractDoacoesEfetuadas(allPagesText);
        doacoesEfetuadas.addAll(extractDoacoesDiretamenteNaDeclaracao(
                allPagesText, "ECA", CODIGO_DOACAO_ECA,
                "PESSOA IDOSA", "ESTATUTO DO IDOSO"));
        doacoesEfetuadas.addAll(extractDoacoesDiretamenteNaDeclaracao(
                allPagesText, "IDOSA", CODIGO_DOACAO_IDOSO,
                "DECLARAÇÃO - ECA", "DECLARACAO - ECA", " - ECA"));
        log.info("🎁 Doações efetuadas: {} encontradas", doacoesEfetuadas.size());

        // Desconto simplificado não admite dedução de incentivo: mantém o RESUMO.
        if (!"SIMPLIFICADO".equals(tipoTributacao)) {
            deducaoIncentivo = reconciliarDeducaoIncentivoDoacoes(deducaoIncentivo, doacoesEfetuadas);
        }
        if (deducaoIncentivo != null && deducaoIncentivo.compareTo(BigDecimal.ZERO) > 0) {
            log.info("💰 Dedução de incentivo (final): {}", deducaoIncentivo);
        }

        // Fontes pagadoras — extrair de todas as páginas (seção PJ pode continuar após a 1ª)
        List<FontePagadora> fontesPagadoras = extractFontesPagadoras(allPagesText);
        log.info("🏢 Fontes pagadoras: {} encontradas", fontesPagadoras.size());

        // Controle da declaração
        String controle = extractString(allPagesText, CONTROLE_PATTERN);
        log.info("🔢 Controle: {}", controle);

        // Dependentes
        List<DependenteInfo> dependentes = extractDependentes(primeiraPageText);
        log.info("👨‍👩‍👧 Dependentes: {} encontrados, total dedução: {}", dependentes.size(), totalDeducaoDependentes);

        // Alimentandos
        List<DependenteInfo> alimentandos = extractAlimentandos(primeiraPageText);
        log.info("🍽️ Alimentandos: {} encontrados", alimentandos.size());

        IrpfDeclaracaoData conferido = IrpfDeclaracaoConsistencia.aplicar(IrpfDeclaracaoData.builder()
                .cpfTitular(cpf)
                .anoCalendario(anoCalendario)
                .tipoTributacao(tipoTributacao)
                .rendimentosTributaveisTotal(rendimentosTributaveis)
                .rendimentosTributaveisTitularPJ(rendimentosTributaveisTitularPJ)
                .rendimentosTributaveisDependentesPJ(rendimentosTributaveisDependentesPJ)
                .rendimentosTributaveisTitularPF(rendimentosTributaveisTitularPF)
                .rendimentosTributaveisDependentesPF(rendimentosTributaveisDependentesPF)
                .rendimentosAcumuladosTitular(rendimentosAcumuladosTitular)
                .rendimentosAcumuladosDependentes(rendimentosAcumuladosDependentes)
                .resultadoAtividadeRural(resultadoAtividadeRural)
                .descontoSimplificado(descontoSimplificado)
                .deducoesTotal(deducoes)
                .baseCalculoImposto(baseCalculoImposto)
                .impostoDevido(impostoDevido)
                .deducaoIncentivo(deducaoIncentivo)
                .impostoDevidoI(impostoDevidoI)
                .contribuicaoPatronalPrevidenciaSocial(contribuicaoPrevEmpregadorDomestico)
                .impostoSobreRRA(impostoDevidoRRA)
                .impostoSobreLei14754(impostoDevidoLei14754)
                .totalImpostoDevido(totalImpostoDevido)
                .impostoPagoTotal(impostoPagoTotal)
                .impostoRestituir(impostoRestituir)
                .saldoImpostoPagar(saldoImpostoPagar)
                .build());
        rendimentosTributaveis = conferido.getRendimentosTributaveisTotal();
        rendimentosTributaveisTitularPF = conferido.getRendimentosTributaveisTitularPF();
        baseCalculoImposto = conferido.getBaseCalculoImposto();
        impostoDevido = conferido.getImpostoDevido();
        impostoDevidoI = conferido.getImpostoDevidoI();
        impostoRestituir = conferido.getImpostoRestituir();
        saldoImpostoPagar = conferido.getSaldoImpostoPagar();

        return new IncomeTaxDeclarationService.IncomeTaxInfo(
                nome, cpf, anoCalendario, exercicio,
                baseCalculoImposto, impostoDevido, deducaoIncentivo, impostoDevidoI,
                contribuicaoPrevEmpregadorDomestico, impostoDevidoII, impostoDevidoRRA,
                impostoDevidoLei14754,
                totalImpostoDevido, saldoImpostoPagar,
                rendimentosTributaveis, deducoes, impostoRetidoFonteTitular, impostoPagoTotal, impostoRestituir,
                deducoesContribPrevOficial, deducoesContribPrevRRA, deducoesContribPrevCompl,
                deducoesDependentes, deducoesInstrucao, deducoesMedicas,
                deducoesPensaoJudicial, deducoesPensaoEscritura, deducoesPensaoRRA, deducoesLivroCaixa,
                impostoRetidoFonteDependentes, carneLeaoTitular, carneLeaoDependentes,
                impostoComplementar, impostoPagoExterior, impostoRetidoFonteLei11033, impostoRetidoRRA,
                descontoSimplificado, aliquotaEfetiva,
                tipoTributacao, dataNascimento, tituloEleitoral, tipoDeclaracao, dataEntrega,
                bensAnterior, bensAtual, dividasAnterior, dividasAtual,
                rendimentosIsentos, rendimentosTributacaoExclusiva,
                pagamentosEfetuados,
                fontesPagadoras,
                controle,
                dependentes,
                totalDeducaoDependentes,
                alimentandos,
                // Linhas individuais de rendimentos tributáveis
                rendimentosTributaveisTitularPJ, rendimentosTributaveisDependentesPJ,
                rendimentosTributaveisTitularPF, rendimentosTributaveisDependentesPF,
                resultadoAtividadeRural, rendimentosAcumuladosTitular, rendimentosAcumuladosDependentes,
                // Outras informações
                impostoPagoGanhosCapital, impostoDevidoGanhosCapital,
                impostoDevidoGanhosCapitalMoedaEstrangeira, impostoPagoGanhosCapitalMoedaEstrangeira,
                impostoPagoRendaVariavel, impostoDevidoGanhosLiquidosRendaVariavel,
                impostoAPagarGanhosCapitalMoedaEstrangeira,
                rendimentosTributaveisExigSuspensa, depositosJudiciais,
                impostoDiferidoGanhosCapital, doacoesPartidosPoliticos,
                // Doações efetuadas
                doacoesEfetuadas);
    }

    /**
     * Valor com centavos em ponto ({@code 186,721.08}, {@code 0.00}).
     * O grupo com milhar pode colar no número seguinte ({@code 14,036.6639,931.20}).
     * O grupo sem milhar não pode encostar em outro dígito ou ponto (CPF, CNPJ, recibo, lei).
     */
    private static final Pattern VALOR_AMERICANO_PATTERN = Pattern.compile(
            "(?<![.,])\\d{1,3}(?:,\\d{3})+\\.\\d{2}(?![,.])|(?<![\\d.,])\\d{1,3}\\.\\d{2}(?![\\d.,])");

    /**
     * Troca o token americano pelo formato que os regex já leem ({@code 186.721,08}).
     * Valor brasileiro, CPF, CNPJ, recibo e número de lei permanecem iguais.
     */
    static String normalizarValoresAmericanos(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        Matcher matcher = VALOR_AMERICANO_PATTERN.matcher(text);
        StringBuilder out = new StringBuilder();
        while (matcher.find()) {
            String brasileiro = matcher.group()
                    .replace(",", "\u0001")
                    .replace(".", ",")
                    .replace("\u0001", ".");
            matcher.appendReplacement(out, Matcher.quoteReplacement(brasileiro));
        }
        matcher.appendTail(out);
        return out.toString();
    }

    /**
     * Converte string monetária brasileira para BigDecimal.
     */
    private BigDecimal parseMonetaryString(String valorStr) {
        if (valorStr == null) return null;
        try {
            return new BigDecimal(valorStr.replace(".", "").replace(",", "."));
        } catch (NumberFormatException e) {
            log.warn("⚠️ Erro ao converter valor monetário: {}", valorStr);
            return null;
        }
    }

    /**
     * Extrai pagamentos efetuados do texto completo do PDF.
     * Layout da seção PAGAMENTOS EFETUADOS (cada campo em linha separada):
     *   código
     *   nome do beneficiário
     *   CPF/CNPJ do beneficiário
     *   valor pago
     */
    private List<PagamentoEfetuado> extractPagamentosEfetuados(String allPagesText) {
        List<PagamentoEfetuado> pagamentos = new ArrayList<>();
        if (allPagesText == null) return pagamentos;

        // Encontrar a seção de PAGAMENTOS EFETUADOS
        int idx = allPagesText.toUpperCase().indexOf("PAGAMENTOS EFETUADOS");
        if (idx < 0) return pagamentos;

        // Pegar uma janela de texto após o cabeçalho (até DOAÇÕES ou DECLARAÇÃO DE BENS)
        String section = allPagesText.substring(idx);
        int endIdx = -1;
        String upper = section.toUpperCase();
        int doacoes = upper.indexOf("DOAÇÕES EFETUADAS");
        if (doacoes < 0) doacoes = upper.indexOf("DOACOES EFETUADAS");
        int bens = upper.indexOf("DECLARAÇÃO DE BENS");
        if (bens < 0) bens = upper.indexOf("DECLARACAO DE BENS");
        if (doacoes > 0 && (bens < 0 || doacoes < bens)) endIdx = doacoes;
        else if (bens > 0) endIdx = bens;
        if (endIdx > 0) section = section.substring(0, endIdx);
        section = normalizarSecaoPagamentos(section);

        log.debug("📋 Seção PAGAMENTOS EFETUADOS ({} chars): {}", section.length(),
                section.substring(0, Math.min(400, section.length())).replace("\n", "\\n"));

        // Tentar padrão estruturado multilinha
        Matcher m = PAGAMENTO_ENTRY_PATTERN.matcher(section);
        while (m.find()) {
            pagamentos.add(buildPagamentoFromMatch(m, resolverNomePessoaVinculada(section, m.start())));
        }

        // Inline (SERPRO / nome juntado): sempre complementar — ENTRY parcial
        // (só algumas clínicas) não pode bloquear linhas já normalizadas numa só.
        Matcher inline = PAGAMENTO_INLINE_PATTERN.matcher(section);
        while (inline.find()) {
            PagamentoEfetuado p = buildPagamentoFromMatch(inline,
                    resolverNomePessoaVinculada(section, inline.start()));
            mesclarPagamento(pagamentos, p);
        }

        // Fallback: extração posicional linha a linha
        if (pagamentos.isEmpty()) {
            pagamentos = extractPagamentosPositional(section);
        }

        return pagamentos;
    }

    /**
     * Inclui pagamento se novo; se já existe mesmo código+doc+valor, troca pelo nome mais longo
     * (INLINE após juntarNomeQuebrado costuma ser mais completo que ENTRY).
     */
    private static void mesclarPagamento(List<PagamentoEfetuado> existentes, PagamentoEfetuado candidato) {
        if (candidato == null) {
            return;
        }
        String cod = candidato.getCodigo();
        String doc = candidato.getCpfCnpj();
        BigDecimal valor = candidato.getValorPago();
        for (int i = 0; i < existentes.size(); i++) {
            PagamentoEfetuado e = existentes.get(i);
            if (e == null) {
                continue;
            }
            boolean mesmoCod = cod == null ? e.getCodigo() == null : cod.equals(e.getCodigo());
            boolean mesmoDoc = doc == null ? e.getCpfCnpj() == null : doc.equals(e.getCpfCnpj());
            boolean mesmoValor = valor == null
                    ? e.getValorPago() == null
                    : e.getValorPago() != null && valor.compareTo(e.getValorPago()) == 0;
            if (mesmoCod && mesmoDoc && mesmoValor) {
                String nomeNovo = candidato.getNomeBeneficiario();
                String nomeAntigo = e.getNomeBeneficiario();
                int lenNovo = nomeNovo == null ? 0 : nomeNovo.length();
                int lenAntigo = nomeAntigo == null ? 0 : nomeAntigo.length();
                if (lenNovo > lenAntigo) {
                    existentes.set(i, candidato);
                }
                return;
            }
        }
        existentes.add(candidato);
    }

    private PagamentoEfetuado buildPagamentoFromMatch(Matcher m, String nomePessoaVinculada) {
        String codigo = m.group(1).trim();
        String nome = m.group(2).trim();
        String cnpj = m.group(3).replaceAll("\\s+", "");
        String nit = m.group(4) != null ? m.group(4).trim() : null;
        BigDecimal valor = parseMonetaryString(m.group(5));
        BigDecimal parcNaoDedutivel = m.group(6) != null ? parseMonetaryString(m.group(6)) : null;
        log.info("💳 Pagamento encontrado: cód={}, nome={}, cnpj={}, valor={}, parc={}, nit={}, vinculado={}",
                codigo, nome, cnpj, valor, parcNaoDedutivel, nit, nomePessoaVinculada);
        return new PagamentoEfetuado(codigo, nome, cnpj, valor, parcNaoDedutivel, nit, nomePessoaVinculada);
    }

    /**
     * Último cabeçalho {@code Titular} / {@code Dependente:} / {@code Alimentando:}
     * antes da posição do pagamento. Repetição de "PAGAMENTOS EFETUADOS" não limpa o contexto.
     */
    static String resolverNomePessoaVinculada(String section, int posicaoPagamento) {
        if (section == null || posicaoPagamento <= 0) {
            return null;
        }
        String antes = section.substring(0, Math.min(posicaoPagamento, section.length()));
        Matcher ctx = CONTEXTO_PESSOA_PAGAMENTO.matcher(antes);
        String ultimo = null;
        while (ctx.find()) {
            if (ctx.group(1) != null) {
                ultimo = null; // Titular
            } else if (ctx.group(3) != null) {
                String nome = ctx.group(3).trim();
                ultimo = nome.isEmpty() ? null : nome;
            }
        }
        return ultimo;
    }

    private static final Pattern CONTEXTO_PESSOA_PAGAMENTO = Pattern.compile(
            "(?im)^\\s*(?:(Titular)\\s*$|(Dependente|Alimentando)\\s*:\\s*(.+?)\\s*$)",
            Pattern.MULTILINE);

    /** Dependente/alimentando em linha única: código, nome, nascimento, CPF. */
    private static final Pattern PESSOA_RELACIONADA_INLINE = Pattern.compile(
            "(?m)^\\s*(\\d{2})\\s+"
                    + "([A-ZÁÉÍÓÚÀÈÌÒÙÂÊÎÔÛÃÕÇ][A-ZÁÉÍÓÚÀÈÌÒÙÂÊÎÔÛÃÕÇa-záéíóúàèìòùâêîôûãõç\\s]{2,}?)\\s+"
                    + "(\\d{2}/\\d{2}/\\d{4})\\s+"
                    + "(\\d{3}\\.\\d{3}\\.\\d{3}-\\d{2})\\s*$",
            Pattern.UNICODE_CASE | Pattern.MULTILINE);

    /**
     * Ordem: espaços em doc/valor → separar códigos colados → juntar nome multilinha.
     * Separar depois de juntar valor evita que {@code 2024,\\n21} seja recolado como monetário.
     */
    static String normalizarSecaoPagamentos(String section) {
        return juntarNomeQuebradoPagamento(
                separarPagamentosColados(
                        juntarEspacosValorPagamento(
                                juntarEspacosDocumentoPagamento(section))));
    }

    /**
     * iText às vezes cola o próximo código na mesma linha da descrição anterior:
     * {@code ...NF 3789, DE 14/10/2024,21 CR CLINICA MEDICA...}
     * Insere quebra antes do código para o INLINE ancorado em {@code ^} casar.
     * Lookbehinds de largura fixa (Java não aceita {@code {3,}} variável).
     */
    static String separarPagamentosColados(String section) {
        if (section == null || section.isEmpty()) {
            return section;
        }
        String step1 = PAGAMENTO_COLADO_APOS_PALAVRA.matcher(section).replaceAll("\n$1 ");
        return PAGAMENTO_COLADO_APOS_ANO.matcher(step1).replaceAll("\n$1 ");
    }

    /** Ex.: {@code 2024,21 CR} — ano + vírgula + código. */
    private static final Pattern PAGAMENTO_COLADO_APOS_ANO = Pattern.compile(
            "(?<=\\d{4}[,.:;])(\\d{1,3})\\s+(?=[A-ZÁÉÍÓÚÀÈÌÒÙÂÊÎÔÛÃÕÇ]{2})",
            Pattern.UNICODE_CASE);

    /** Ex.: {@code LTDA,21 CR} / {@code Descrição:21 NOME} — 3 letras + pontuação + código. */
    private static final Pattern PAGAMENTO_COLADO_APOS_PALAVRA = Pattern.compile(
            "(?<=[A-Za-zÀ-úÁÉÍÓÚÂÊÔÃÕÇáéíóúâêôãõç]{3}[,.:;])(\\d{1,3})\\s+"
                    + "(?=[A-ZÁÉÍÓÚÀÈÌÒÙÂÊÎÔÛÃÕÇ]{2})",
            Pattern.UNICODE_CASE);

    /**
     * Junta nome quebrado em várias linhas com a linha de CNPJ/CPF + valores,
     * para o {@link #PAGAMENTO_INLINE_PATTERN} casar.
     * Ex.: {@code 21 CR CLINICA MEDICA DE GINECOLOGIA E} + {@code OSTETRICIA LTDA}
     * + {@code 45.127.670/0001-01 800,00 0,00}
     */
    static String juntarNomeQuebradoPagamento(String section) {
        if (section == null || section.isEmpty()) {
            return section;
        }
        String[] lines = section.split("\\r?\\n", -1);
        List<String> out = new ArrayList<>(lines.length);
        Pattern startIncomplete = Pattern.compile("^(\\s*)(\\d{1,3})\\s+(.+?)\\s*$");
        Pattern hasDocumento = Pattern.compile(
                "[\\d]{2,3}\\.[\\d]{3}\\.[\\d]{3}(?:/[\\d]{4}-[\\d]{2}|-[\\d]{2})");
        Pattern docValorLine = Pattern.compile(
                "^\\s*([\\d]{2,3}\\.[\\d]{3}\\.[\\d]{3}/[\\d]{4}-[\\d]{2}|[\\d]{3}\\.[\\d]{3}\\.[\\d]{3}-[\\d]{2})\\s+"
                        + "([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})(?:\\s+([\\d]{1,3}(?:[.]\\d{3})*,\\d{2}))?\\s*$");
        Pattern novoCodigo = Pattern.compile("^\\s*\\d{1,3}(?:\\s+|$)");

        int i = 0;
        while (i < lines.length) {
            String line = lines[i];
            Matcher start = startIncomplete.matcher(line);
            if (start.matches() && !hasDocumento.matcher(line).find()) {
                String indent = start.group(1);
                String codigo = start.group(2);
                StringBuilder nome = new StringBuilder(start.group(3).trim());
                int j = i + 1;
                boolean joined = false;
                while (j < lines.length && (j - i) <= 6) {
                    String next = lines[j];
                    String trimmed = next == null ? "" : next.trim();
                    if (trimmed.isEmpty()) {
                        j++;
                        continue;
                    }
                    if (docValorLine.matcher(trimmed).matches()) {
                        out.add(indent + codigo + " " + nome + " " + trimmed);
                        i = j + 1;
                        joined = true;
                        break;
                    }
                    String lower = trimmed.toLowerCase();
                    if (lower.startsWith("descri")
                            || lower.startsWith("titular")
                            || lower.startsWith("dependente")
                            || lower.startsWith("alimentando")
                            || lower.startsWith("página")
                            || lower.startsWith("pagina")
                            || hasDocumento.matcher(trimmed).find()
                            || novoCodigo.matcher(trimmed).find()) {
                        break;
                    }
                    nome.append(' ').append(trimmed);
                    j++;
                }
                if (joined) {
                    continue;
                }
            }
            out.add(line);
            i++;
        }
        return String.join("\n", out);
    }

    /**
     * CPF/CNPJ da seção de pagamentos às vezes saem com espaços no meio
     * ({@code 7 41 .486 .484-72}). Junta só quando o resultado é um documento válido.
     */
    static String juntarEspacosDocumentoPagamento(String section) {
        if (section == null || section.isEmpty()) {
            return section;
        }
        Matcher matcher = DOCUMENTO_PAGAMENTO_COM_ESPACO.matcher(section);
        StringBuilder out = new StringBuilder();
        int cursor = 0;
        while (cursor < section.length() && matcher.find(cursor)) {
            String compacto = matcher.group().replaceAll("[ \\t]", "");
            if (CPF_LIMPO.matcher(compacto).matches() || CNPJ_LIMPO.matcher(compacto).matches()) {
                out.append(section, cursor, matcher.start());
                out.append(compacto);
                cursor = matcher.end();
            } else {
                out.append(section, cursor, matcher.start() + 1);
                cursor = matcher.start() + 1;
            }
        }
        out.append(section.substring(cursor));
        return out.toString();
    }

    /** Valor BR com espaço após a vírgula ({@code 3.453, 11} → {@code 3.453,11}). */
    static String juntarEspacosValorPagamento(String section) {
        if (section == null || section.isEmpty()) {
            return section;
        }
        return VALOR_BR_COM_ESPACO.matcher(section).replaceAll("$1,$2");
    }

    private static final Pattern DOCUMENTO_PAGAMENTO_COM_ESPACO = Pattern.compile(
            "(?<![\\d./-])(?:"
                    + "\\d[\\d \\t]{0,12}\\.[\\d \\t]{0,12}\\.[\\d \\t]{0,12}-[\\d \\t]{1,6}"
                    + "|\\d[\\d \\t]{0,8}\\.[\\d \\t]{0,10}\\.[\\d \\t]{0,10}/[\\d \\t]{0,12}-[\\d \\t]{1,6}"
                    + ")(?![\\d./-])");

    private static final Pattern CPF_LIMPO = Pattern.compile("\\d{3}\\.\\d{3}\\.\\d{3}-\\d{2}");
    private static final Pattern CNPJ_LIMPO = Pattern.compile("\\d{2}\\.\\d{3}\\.\\d{3}/\\d{4}-\\d{2}");
    /**
     * Valor BR com espaço após a vírgula ({@code 3.453, 11}).
     * Não cola {@code 2024,\\n21 CR...} (código de pagamento após data) — exige que
     * após os 2 dígitos não venha nome em letras.
     */
    private static final Pattern VALOR_BR_COM_ESPACO = Pattern.compile(
            "(\\d{1,3}(?:\\.\\d{3})*),\\s+(\\d{2})(?!\\s*[A-Za-zÀ-úÁÉÍÓÚÂÊÔÃÕÇáéíóúâêôãõç])");

    /**
     * Extração posicional de pagamentos quando o regex estruturado falha.
     * Estratégia: após o cabeçalho "CÓD. / NOME DO BENEFICIÁRIO / ...",
     * coletar linhas com: código, nome, CNPJ/CPF, valor pago, [parc. não dedutível], [NIT].
     */
    private List<PagamentoEfetuado> extractPagamentosPositional(String section) {
        List<PagamentoEfetuado> pagamentos = new ArrayList<>();
        String[] lines = section.split("\\r?\\n");

        Pattern codigoLine = Pattern.compile("^\\s*(\\d{1,3})\\s*$");
        Pattern cnpjLine = Pattern.compile("^\\s*([\\d]{2,3}\\.[\\d]{3}\\.[\\d]{3}/[\\d]{4}-[\\d]{2}|[\\d]{3}\\.[\\d]{3}\\.[\\d]{3}-[\\d]{2})\\s*$");
        Pattern valorLine = Pattern.compile("^\\s*([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})\\s*$");
        Pattern nitFormattedLine = Pattern.compile("^\\s*([\\d]{3}\\.[\\d]{5}\\.[\\d]{2}-[\\d])\\s*$");
        Pattern nitPlainLine = Pattern.compile("^\\s*(\\d{11})\\s*$");

        String nomePessoaVinculada = null;
        int i = 0;
        while (i < lines.length) {
            Matcher ctx = CONTEXTO_PESSOA_PAGAMENTO.matcher(lines[i]);
            if (ctx.matches()) {
                if (ctx.group(1) != null) {
                    nomePessoaVinculada = null;
                } else if (ctx.group(3) != null) {
                    String nome = ctx.group(3).trim();
                    nomePessoaVinculada = nome.isEmpty() ? null : nome;
                }
                i++;
                continue;
            }
            Matcher codM = codigoLine.matcher(lines[i]);
            if (codM.matches()) {
                String codigo = codM.group(1);
                int j = i + 1;
                while (j < lines.length && lines[j].trim().isEmpty()) j++;
                if (j >= lines.length) { i++; continue; }
                String nome = lines[j].trim();
                int k = j + 1;
                while (k < lines.length && lines[k].trim().isEmpty()) k++;
                if (k >= lines.length) { i++; continue; }
                Matcher cnpjM = cnpjLine.matcher(lines[k]);
                if (!cnpjM.matches()) { i++; continue; }
                String cnpj = cnpjM.group(1);

                int l = k + 1;
                while (l < lines.length && lines[l].trim().isEmpty()) l++;
                if (l >= lines.length) { i++; continue; }

                String nit = null;
                String lineAfterCpf = lines[l].trim();
                Matcher nitFmtM = nitFormattedLine.matcher(lineAfterCpf);
                Matcher nitPlainM = nitPlainLine.matcher(lineAfterCpf);
                if (nitFmtM.matches()) {
                    nit = nitFmtM.group(1);
                    l++;
                    while (l < lines.length && lines[l].trim().isEmpty()) l++;
                } else if (nitPlainM.matches()) {
                    nit = nitPlainM.group(1);
                    l++;
                    while (l < lines.length && lines[l].trim().isEmpty()) l++;
                }

                if (l >= lines.length) { i++; continue; }
                Matcher valorM = valorLine.matcher(lines[l]);
                if (!valorM.matches()) { i++; continue; }
                BigDecimal valor = parseMonetaryString(valorM.group(1));

                BigDecimal parcNaoDedutivel = null;
                int next = l + 1;
                while (next < lines.length && lines[next].trim().isEmpty()) next++;
                if (next < lines.length) {
                    Matcher parcM = valorLine.matcher(lines[next]);
                    if (parcM.matches()) {
                        parcNaoDedutivel = parseMonetaryString(parcM.group(1));
                        l = next;
                    }
                }

                pagamentos.add(new PagamentoEfetuado(
                        codigo, nome, cnpj, valor, parcNaoDedutivel, nit, nomePessoaVinculada));
                log.info("💳 Pagamento posicional: cód={}, nome={}, cnpj={}, valor={}, parc={}, nit={}, vinculado={}",
                        codigo, nome, cnpj, valor, parcNaoDedutivel, nit, nomePessoaVinculada);
                i = l + 1;
                continue;
            }
            i++;
        }
        return pagamentos;
    }

    /**
     * Extrai doações efetuadas do texto completo do PDF.
     * Estrutura similar à de pagamentos; "Sem Informações" retorna lista vazia.
     */
    private List<DoacaoEfetuada> extractDoacoesEfetuadas(String allPagesText) {
        List<DoacaoEfetuada> doacoes = new ArrayList<>();
        if (allPagesText == null) return doacoes;

        String upper = allPagesText.toUpperCase();
        int idx = upper.indexOf("DOA");
        // Encontrar especificamente "DOAÇÕES EFETUADAS"
        while (idx >= 0) {
            String snippet = upper.substring(idx, Math.min(idx + 30, upper.length()));
            if (snippet.contains("EFETUADAS") || snippet.contains("EFETUADA")) break;
            idx = upper.indexOf("DOA", idx + 1);
        }
        if (idx < 0) return doacoes;

        // Pegar janela da seção
        String section = allPagesText.substring(idx);
        String sectionUpper = section.toUpperCase();

        // Verificar "Sem Informações"
        if (sectionUpper.substring(0, Math.min(200, sectionUpper.length())).contains("SEM INFORMA")) {
            log.debug("🎁 DOAÇÕES EFETUADAS: Sem Informações");
            return doacoes;
        }

        // Delimitar seção até próximo cabeçalho
        int endIdx = -1;
        int bens = sectionUpper.indexOf("DECLARACAO DE BENS");
        if (bens < 0) bens = sectionUpper.indexOf("DECLARAÇÃO DE BENS");
        int pagamentos = sectionUpper.indexOf("PAGAMENTOS EFETUADOS");
        if (bens > 0) endIdx = bens;
        if (pagamentos > 0 && (endIdx < 0 || pagamentos < endIdx)) endIdx = pagamentos;
        if (endIdx > 0) section = section.substring(0, endIdx);

        log.debug("🎁 Seção DOAÇÕES EFETUADAS ({} chars): {}", section.length(),
                section.substring(0, Math.min(300, section.length())).replace("\n", "\\n"));

        // Padrão estruturado igual ao de pagamentos (cada campo em linha)
        Pattern entryPattern = Pattern.compile(
                "(?m)^\\s*(\\d{1,3})\\s*\\n([^\\n]{3,80})\\n([\\d]{2,3}\\.[\\d]{3}\\.[\\d]{3}[/-][\\d]{4}-[\\d]{2}|[\\d]{3}\\.[\\d]{3}\\.[\\d]{3}-[\\d]{2})\\s*\\n([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})",
                Pattern.UNICODE_CASE | Pattern.MULTILINE);

        Matcher m = entryPattern.matcher(section);
        while (m.find()) {
            String codigo = m.group(1).trim();
            String nome = m.group(2).trim();
            String cnpj = m.group(3).trim();
            BigDecimal valor = parseMonetaryString(m.group(4));
            doacoes.add(new DoacaoEfetuada(codigo, nome, cnpj, valor));
            log.info("🎁 Doação encontrada: cód={}, nome={}, cnpj={}, valor={}", codigo, nome, cnpj, valor);
        }

        // Fallback: linha inline SERPRO (ex.: 2018 Cristiano)
        // "41 FEDERACAO NACIONAL DAS ASSOCIACOES DO 34.267.237/0001-55 1.000,00 0,00"
        // próxima linha pode continuar o nome: "PESSOAL DA CEF FENAE"
        if (doacoes.isEmpty()) {
            Matcher inline = PAGAMENTO_INLINE_PATTERN.matcher(section);
            while (inline.find()) {
                String codigo = inline.group(1).trim();
                String nome = inline.group(2).trim();
                String cnpj = inline.group(3).trim();
                BigDecimal valor = parseMonetaryString(inline.group(5));
                if (valor == null) {
                    continue;
                }
                doacoes.add(new DoacaoEfetuada(codigo, nome, cnpj, valor));
                log.info("🎁 Doação inline: cód={}, nome={}, cnpj={}, valor={}", codigo, nome, cnpj, valor);
            }
        }

        // Fallback posicional
        if (doacoes.isEmpty()) {
            String[] lines = section.split("\\r?\\n");
            Pattern codigoLine = Pattern.compile("^\\s*(\\d{1,3})\\s*$");
            Pattern cnpjLine = Pattern.compile("^\\s*([\\d]{2,3}\\.[\\d]{3}\\.[\\d]{3}/[\\d]{4}-[\\d]{2}|[\\d]{3}\\.[\\d]{3}\\.[\\d]{3}-[\\d]{2})\\s*$");
            Pattern valorLine = Pattern.compile("^\\s*([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})\\s*$");
            int i = 0;
            while (i < lines.length) {
                Matcher codM = codigoLine.matcher(lines[i]);
                if (codM.matches()) {
                    String codigo = codM.group(1);
                    int j = i + 1; while (j < lines.length && lines[j].trim().isEmpty()) j++;
                    if (j >= lines.length) { i++; continue; }
                    String nome = lines[j].trim();
                    int k = j + 1; while (k < lines.length && lines[k].trim().isEmpty()) k++;
                    if (k >= lines.length) { i++; continue; }
                    Matcher cnpjM = cnpjLine.matcher(lines[k]);
                    if (!cnpjM.matches()) { i++; continue; }
                    String cnpj = cnpjM.group(1);
                    int l = k + 1; while (l < lines.length && lines[l].trim().isEmpty()) l++;
                    if (l >= lines.length) { i++; continue; }
                    Matcher valorM = valorLine.matcher(lines[l]);
                    if (!valorM.matches()) { i++; continue; }
                    BigDecimal valor = parseMonetaryString(valorM.group(1));
                    doacoes.add(new DoacaoEfetuada(codigo, nome, cnpj, valor));
                    log.info("🎁 Doação posicional: cód={}, nome={}, cnpj={}, valor={}", codigo, nome, cnpj, valor);
                    i = l + 1;
                    continue;
                }
                i++;
            }
        }

        return doacoes;
    }

    /**
     * Extrai doações informadas diretamente na declaração (ECA cód. 40 / Pessoa Idosa cód. 43).
     * Distintas de DOAÇÕES EFETUADAS. Não corta em "Página N de M": as seções costumam
     * vir em páginas consecutivas (Helena 2023: ECA na 7, Idoso na 8).
     */
    private List<DoacaoEfetuada> extractDoacoesDiretamenteNaDeclaracao(
            String allPagesText, String secaoToken, String codigo, String... extraEndMarkers) {
        List<DoacaoEfetuada> doacoes = new ArrayList<>();
        if (allPagesText == null) {
            return doacoes;
        }

        String upper = allPagesText.toUpperCase();
        int idx = indexOfDoacaoDiretaSecao(upper, secaoToken);
        if (idx < 0) {
            return doacoes;
        }

        String section = allPagesText.substring(idx);
        String sectionUpper = section.toUpperCase();

        if (sectionUpper.substring(0, Math.min(200, sectionUpper.length())).contains("SEM INFORMA")) {
            log.debug("🎁 DOAÇÕES DIRETAMENTE NA DECLARAÇÃO - {}: Sem Informações", secaoToken);
            return doacoes;
        }

        int endIdx = -1;
        List<String> endMarkers = new ArrayList<>(List.of(DOACAO_DIRETA_END_MARKERS));
        if (extraEndMarkers != null) {
            Collections.addAll(endMarkers, extraEndMarkers);
        }
        for (String marker : endMarkers) {
            int pos = sectionUpper.indexOf(marker.toUpperCase(), 50);
            if (pos > 0 && (endIdx < 0 || pos < endIdx)) {
                endIdx = pos;
            }
        }
        if (endIdx > 0) {
            section = section.substring(0, endIdx);
        }

        log.debug("🎁 Seção DOAÇÕES {} direta ({} chars): {}", secaoToken, section.length(),
                section.substring(0, Math.min(300, section.length())).replace("\n", "\\n"));

        Matcher inline = ECA_DIRETA_INLINE_PATTERN.matcher(section);
        while (inline.find()) {
            adicionarDoacaoDireta(doacoes, codigo, secaoToken, inline.group(1), inline.group(2),
                    inline.group(3), inline.group(4), "");
        }

        if (doacoes.isEmpty()) {
            Matcher loose = ECA_DIRETA_LOOSE_PATTERN.matcher(section);
            while (loose.find()) {
                adicionarDoacaoDireta(doacoes, codigo, secaoToken, loose.group(1), loose.group(2),
                        loose.group(3), loose.group(4), "solta");
            }
        }

        if (doacoes.isEmpty()) {
            String[] lines = section.split("\\r?\\n");
            Pattern cnpjLine = Pattern.compile(
                    "^\\s*([\\d]{2,3}\\.[\\d]{3}\\.[\\d]{3}/[\\d]{4}-[\\d]{2})\\s*$");
            Pattern valorLine = Pattern.compile("^\\s*([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})\\s*$");
            Pattern tipoLine = Pattern.compile("^(Municipal|Estadual|Federal|Distrital)$", Pattern.CASE_INSENSITIVE);

            for (int i = 0; i < lines.length; i++) {
                Matcher cnpjM = cnpjLine.matcher(lines[i]);
                if (!cnpjM.matches()) {
                    continue;
                }
                String cnpj = cnpjM.group(1);
                String fundo = "";
                String tipo = "";
                for (int j = i - 1; j >= Math.max(0, i - 4); j--) {
                    String line = lines[j].trim();
                    if (line.isEmpty() || line.toUpperCase().contains("FUNDO")
                            || line.toUpperCase().contains("CNPJ") || line.toUpperCase().contains("VALOR")
                            || line.toUpperCase().contains("TIPO")) {
                        continue;
                    }
                    if (tipoLine.matcher(line).matches()) {
                        tipo = line;
                    } else if (fundo.isEmpty()) {
                        fundo = line;
                    }
                }
                BigDecimal valor = null;
                for (int k = i + 1; k < Math.min(lines.length, i + 4); k++) {
                    Matcher valorM = valorLine.matcher(lines[k]);
                    if (valorM.matches()) {
                        valor = parseMonetaryString(valorM.group(1));
                        break;
                    }
                }
                if (valor == null) {
                    Matcher inlineCnpj = Pattern.compile(
                            cnpj + "\\s+([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})").matcher(lines[i]);
                    if (inlineCnpj.find()) {
                        valor = parseMonetaryString(inlineCnpj.group(1));
                    }
                }
                if (valor != null) {
                    String nome = tipo.isEmpty() ? fundo : tipo + " - " + fundo;
                    doacoes.add(new DoacaoEfetuada(codigo, nome, cnpj, valor));
                    log.info("🎁 Doação {} direta (posicional): nome={}, cnpj={}, valor={}",
                            secaoToken, nome, cnpj, valor);
                }
            }
        }

        return doacoes;
    }

    private int indexOfDoacaoDiretaSecao(String upper, String secaoToken) {
        for (int searchFrom = 0; searchFrom < upper.length(); ) {
            int d = upper.indexOf("DOA", searchFrom);
            if (d < 0) {
                break;
            }
            String snippet = upper.substring(d, Math.min(d + 90, upper.length()));
            if (snippet.contains("DIRETAMENTE") && secaoDoacaoDiretaCorresponde(snippet, secaoToken)) {
                return d;
            }
            searchFrom = d + 1;
        }
        return -1;
    }

    private boolean secaoDoacaoDiretaCorresponde(String snippet, String secaoToken) {
        if ("ECA".equals(secaoToken)) {
            return snippet.contains("ECA") && !snippet.contains("IDOS");
        }
        if ("IDOSA".equals(secaoToken)) {
            return snippet.contains("IDOSA") || snippet.contains("IDOSO");
        }
        return snippet.contains(secaoToken);
    }

    private void adicionarDoacaoDireta(
            List<DoacaoEfetuada> doacoes, String codigo, String secaoToken,
            String fundoRaw, String cnpjRaw, String valorRaw, String tipoRaw, String origem) {
        String fundo = fundoRaw != null ? fundoRaw.trim() : "";
        String cnpj = cnpjRaw != null ? cnpjRaw.trim() : "";
        BigDecimal valor = parseMonetaryString(valorRaw);
        String tipo = tipoRaw != null ? tipoRaw.trim() : "";
        if (valor == null || fundo.isBlank()) {
            return;
        }
        String nome = tipo.isEmpty() ? fundo : tipo + " - " + fundo;
        doacoes.add(new DoacaoEfetuada(codigo, nome, cnpj, valor));
        log.info("🎁 Doação {} direta{}: nome={}, cnpj={}, valor={}",
                secaoToken, origem.isBlank() ? "" : " (" + origem + ")", nome, cnpj, valor);
    }

    /**
     * Confere a soma das doações individuais (cód. 40–43) com o RESUMO.
     * Soma preenche RESUMO vazio; RESUMO maior e plausível completa seção faltante;
     * RESUMO igual a total/I (valor de imposto vazado) cede à soma.
     */
    private BigDecimal reconciliarDeducaoIncentivoDoacoes(
            BigDecimal deducaoIncentivo, List<DoacaoEfetuada> doacoes) {
        BigDecimal soma = somarDoacoesIncentivo(doacoes);
        BigDecimal resumo = nvlBigDecimal(deducaoIncentivo);
        if (soma.compareTo(BigDecimal.ZERO) == 0) {
            return deducaoIncentivo;
        }
        if (resumo.compareTo(BigDecimal.ZERO) == 0 || resumo.compareTo(soma) == 0) {
            if (resumo.compareTo(BigDecimal.ZERO) == 0) {
                log.info("✅ Dedução de incentivo reconciliada a partir das doações: {}", soma);
            }
            return soma.setScale(2, RoundingMode.HALF_UP);
        }
        // RESUMO 2× uma doação (ECA+Idoso 50/50) — extração incompleta.
        if (resumo.compareTo(soma) > 0
                && resumo.compareTo(soma.multiply(new BigDecimal("3"))) <= 0) {
            log.info("💰 Dedução de incentivo: RESUMO {} prevalece sobre soma parcial {}", resumo, soma);
            return resumo;
        }
        log.info("✅ Dedução de incentivo: soma das doações {} prevalece sobre RESUMO implausível {}",
                soma, resumo);
        return soma.setScale(2, RoundingMode.HALF_UP);
    }

    private BigDecimal somarDoacoesIncentivo(List<DoacaoEfetuada> doacoes) {
        BigDecimal soma = BigDecimal.ZERO;
        if (doacoes == null) {
            return soma;
        }
        for (DoacaoEfetuada d : doacoes) {
            String cod = d.getCodigo() != null ? d.getCodigo().trim() : "";
            if ("40".equals(cod) || "41".equals(cod) || "42".equals(cod) || "43".equals(cod)) {
                if (d.getValorDoado() != null) {
                    soma = soma.add(d.getValorDoado());
                }
            }
        }
        return soma;
    }

    /**
     * Extrai todas as fontes pagadoras da seção "RENDIMENTOS TRIBUTÁVEIS RECEBIDOS DE
     * PESSOA JURÍDICA PELO TITULAR" da página 1.
     *
     * <p>Estratégia: ancora em cada ocorrência de "CNPJ/CPF: XXXXXXXXXX".
     * Para cada CNPJ, coleta o nome da empresa (linhas de texto não-numéricas
     * próximas) e os 5 valores monetários (rendimentos, contrib previdência,
     * imposto retido, 13º salário, IRRF 13º).</p>
     */
    private List<FontePagadora> extractFontesPagadoras(String pageText) {
        List<FontePagadora> result = new ArrayList<>();
        if (pageText == null) return result;

        // Delimitadores da seção
        Pattern secaoInicio = Pattern.compile(
                "RENDIMENTOS\\s+TRIBUT.VEIS\\s+RECEBIDOS\\s+DE\\s+PESSOA\\s+JUR.DICA\\s+PELO\\s+TITULAR",
                Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
        Pattern secaoFim = Pattern.compile(
                "RENDIMENTOS\\s+TRIBUT.VEIS\\s+RECEBIDOS\\s+DE\\s+PESSOA\\s+JUR.DICA\\s+PELOS\\s+DEPENDENTES"
                + "|RENDIMENTOS\\s+TRIBUT.VEIS\\s+RECEBIDOS\\s+DE\\s+PESSOA\\s+F.SICA"
                + "|RENDIMENTOS\\s+ISENTOS",
                Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

        Matcher mInicio = secaoInicio.matcher(pageText);
        if (!mInicio.find()) {
            log.debug("🏢 Seção RENDIMENTOS PJ TITULAR não encontrada na página");
            return result;
        }
        int sectionStart = mInicio.end();

        Matcher mFim = secaoFim.matcher(pageText);
        mFim.region(sectionStart, pageText.length());
        int sectionEnd = mFim.find() ? mFim.start() : pageText.length();

        String section = pageText.substring(sectionStart, sectionEnd);
        log.debug("🏢 Seção RENDIMENTOS PJ ({} chars): {}",
                section.length(), section.substring(0, Math.min(300, section.length())).replace("\n", "\\n"));

        // Padrão de valor monetário
        Pattern valPattern = Pattern.compile("([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})");

        // Padrão CNPJ/CPF
        Pattern cnpjPattern = Pattern.compile(
                "CNPJ/CPF[:\\s]*([\\d]{2}\\.[\\d]{3}\\.[\\d]{3}/[\\d]{4}-[\\d]{2}|[\\d]{3}\\.[\\d]{3}\\.[\\d]{3}-[\\d]{2})",
                Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

        // Coletar posições de todos os CNPJ na seção
        List<int[]> cnpjPos = new ArrayList<>(); // {matchStart, matchEnd, grpStart, grpEnd}
        Matcher mc = cnpjPattern.matcher(section);
        while (mc.find()) {
            cnpjPos.add(new int[]{mc.start(), mc.end(), mc.start(1), mc.end(1)});
        }

        if (cnpjPos.isEmpty()) {
            log.warn("🏢 Nenhum CNPJ/CPF encontrado na seção RENDIMENTOS PJ");
            return result;
        }

        // Palavras de cabeçalho a ignorar ao extrair o nome da empresa
        java.util.Set<String> SKIP = new java.util.HashSet<>(java.util.Arrays.asList(
                "NOME DA FONTE PAGADORA", "REND. RECEBIDOS", "DE PES. JURÍDICA", "DE PES. JURIDICA",
                "CONTR. PREVID.", "OFICIAL", "IMPOSTO RETIDO", "NA FONTE", "13º SALÁRIO", "13 SALÁRIO",
                "IRRF SOBRE 13º", "IRRF SOBRE 13", "SALÁRIO", "SALARIO",
                "(VALORES EM REAIS)", "VALORES EM REAIS", "TOTAL", "CNPJ/CPF"));

        // Para cada CNPJ, o bloco é: do final do CNPJ anterior até o final deste CNPJ
        int prevEnd = 0;
        for (int[] pos : cnpjPos) {
            String cnpj = section.substring(pos[2], pos[3]);

            // Bloco cobre o texto ANTES do CNPJ (desde o fim do anterior) + APÓS até próximo valor/linha
            // Para capturar valores que aparecem APÓS o CNPJ na mesma entrada, expandimos o bloco
            // até encontrar o início do próximo nome de empresa (linha de texto não-numérica após o CNPJ)
            String blockBefore = section.substring(prevEnd, pos[0]);
            prevEnd = pos[1]; // avança para depois do CNPJ

            // Coletar valores monetários do bloco antes do CNPJ
            List<BigDecimal> values = new ArrayList<>();
            Matcher valM = valPattern.matcher(blockBefore);
            while (valM.find()) {
                BigDecimal v = parseMonetaryString(valM.group(1));
                if (v != null) values.add(v);
            }

            // Se menos de 5 valores encontrados antes do CNPJ, buscar depois
            if (values.size() < 5) {
                // Pegar texto até o próximo CNPJ ou fim da seção
                int nextStart = (cnpjPos.indexOf(pos) + 1 < cnpjPos.size())
                        ? cnpjPos.get(cnpjPos.indexOf(pos) + 1)[0]
                        : section.length();
                String blockAfter = section.substring(pos[1], Math.min(nextStart, section.length()));
                valM = valPattern.matcher(blockAfter);
                while (valM.find() && values.size() < 5) {
                    BigDecimal v = parseMonetaryString(valM.group(1));
                    if (v != null) values.add(v);
                }
            }

            // Extrair nome da empresa do bloco anterior ao CNPJ
            String nome = extractNomeEmpresa(blockBefore, SKIP);

            // Mapear os 5 valores na ordem: rendimentos, contribPrev, impostoRetido, decimoTerceiro, irrfDecTerceiro
            BigDecimal rendimentos      = values.size() > 0 ? values.get(0) : null;
            BigDecimal contribPrev      = values.size() > 1 ? values.get(1) : null;
            BigDecimal impostoRetido    = values.size() > 2 ? values.get(2) : null;
            BigDecimal decimoTerceiro   = values.size() > 3 ? values.get(3) : null;
            BigDecimal irrfDecTerceiro  = values.size() > 4 ? values.get(4) : null;

            if (nome != null || cnpj != null) {
                FontePagadora fp = new FontePagadora(nome, cnpj, rendimentos, contribPrev,
                        impostoRetido, decimoTerceiro, irrfDecTerceiro);
                result.add(fp);
                log.info("🏢 Fonte pagadora: nome={}, cnpj={}, rend={}, prev={}, irrf={}, 13o={}, irrf13={}",
                        nome, cnpj, rendimentos, contribPrev, impostoRetido, decimoTerceiro, irrfDecTerceiro);
            }
        }

        return result;
    }

    /**
     * Extrai o nome da empresa de um bloco de texto, ignorando linhas de cabeçalho e números.
     */
    private String extractNomeEmpresa(String block, java.util.Set<String> skipKeywords) {
        if (block == null || block.isEmpty()) return null;
        String[] lines = block.split("[\\r\\n]+");
        StringBuilder name = new StringBuilder();
        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) continue;
            if (trimmed.matches("[\\d.,/\\-\\s]+")) continue; // linha só com números/pontuação
            if (trimmed.matches("(?i)\\(?valores.*")) continue;
            boolean skip = false;
            String upper = trimmed.toUpperCase();
            for (String kw : skipKeywords) {
                if (upper.contains(kw)) { skip = true; break; }
            }
            if (skip) continue;
            if (name.length() > 0) name.append(" ");
            name.append(trimmed);
        }
        String result = name.toString().trim();
        return result.isEmpty() ? null : result;
    }

    // ==========================================
    // DEPENDENTES E ALIMENTANDOS
    // ==========================================

    /**
     * Extrai a lista de dependentes da página 1 da declaração.
     *
     * <p>O PDF armazena os dados em colunas separadas (pdfminer/iText lê coluna a coluna):
     * primeiro os códigos, depois os nomes, depois as datas, depois os CPFs.
     * O método coleta cada grupo na ordem e combina por índice.</p>
     */
    private List<DependenteInfo> extractDependentes(String pageText) {
        return extractPessoas(pageText, "DEPENDENTES", "ALIMENTANDOS");
    }

    /**
     * Extrai a lista de alimentandos da página 1 da declaração.
     */
    private List<DependenteInfo> extractAlimentandos(String pageText) {
        return extractPessoas(pageText, "ALIMENTANDOS",
                "RENDIMENTOS TRIBUT");
    }

    /**
     * True quando a seção (ex. DEPENDENTES) está "Sem Informações" logo após o título.
     */
    private boolean secaoSemInformacoes(String pageText, String sectionMarker) {
        if (pageText == null || sectionMarker == null || sectionMarker.isBlank()) {
            return false;
        }
        String upper = pageText.toUpperCase();
        String marker = sectionMarker.toUpperCase();
        int startIdx = upper.indexOf(marker);
        if (startIdx < 0) {
            return false;
        }
        int from = startIdx + marker.length();
        String snippet = upper.substring(from, Math.min(from + 400, upper.length()));
        String head = snippet.length() > 120 ? snippet.substring(0, 120) : snippet;
        return head.contains("SEM INFORMA");
    }
    private BigDecimal extractTotalDeducaoDependentes(String pageText) {
        Pattern p = Pattern.compile(
                "TOTAL\\s+DE\\s+DEDU[ÇC][ÃA]O\\s+COM\\s+DEPENDENTES[\\s\\S]{0,200}?([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})",
                Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
        return extractValorMonetario(pageText, p);
    }

    /**
     * Extrai a lista de pessoas (dependentes ou alimentandos) de uma seção do PDF.
     *
     * <p>Estratégia: encontrar o bloco entre {@code sectionMarker} e {@code endMarker},
     * depois coletar grupos de: códigos (2 dígitos), nomes (letras maiúsculas), datas (DD/MM/YYYY)
     * e CPFs (XXX.XXX.XXX-XX) em ordem de aparição, combinando por índice.</p>
     */
    private List<DependenteInfo> extractPessoas(String pageText, String sectionMarker, String endMarker) {
        List<DependenteInfo> result = new ArrayList<>();
        if (pageText == null) return result;

        String upper = pageText.toUpperCase();
        int startIdx = upper.indexOf(sectionMarker);
        if (startIdx < 0) return result;
        startIdx += sectionMarker.length();

        int endIdx = upper.indexOf(endMarker, startIdx);
        if (endIdx < 0) endIdx = Math.min(startIdx + 2000, pageText.length()); // limitar janela

        String section = pageText.substring(startIdx, endIdx);

        if (secaoSemInformacoes(pageText, sectionMarker)) {
            log.debug("📋 Seção '{}' com Sem Informações", sectionMarker);
            return result;
        }

        // Layout inline: "21 DEBORA SANTOS ... 09/10/1998 101.130.924-66"
        Matcher inlinePessoa = PESSOA_RELACIONADA_INLINE.matcher(section);
        while (inlinePessoa.find()) {
            String code = inlinePessoa.group(1);
            String name = inlinePessoa.group(2).trim();
            String date = inlinePessoa.group(3);
            String cpf = inlinePessoa.group(4);
            result.add(new DependenteInfo(code, name, date, cpf));
            log.info("👤 Pessoa '{}' (inline) extraída: código={}, nome={}, nasc={}, cpf={}",
                    sectionMarker, code, name, date, cpf);
        }
        if (!result.isEmpty()) {
            return result;
        }

        // Coletar códigos (números de 2 dígitos que não fazem parte de datas/CPFs)
        // Os códigos típicos são: 21 (filho), 22 (filho universitário), 31 (pai/mãe), 41 (menor pobre), etc.
        List<String> codes = new ArrayList<>();
        Pattern codePattern = Pattern.compile("(?<![\\d./])\\b(\\d{2})\\b(?![\\d./])", Pattern.MULTILINE);
        Matcher codeMatcher = codePattern.matcher(section);
        while (codeMatcher.find()) {
            String code = codeMatcher.group(1);
            // Filtrar: deve estar numa linha que contém apenas o código
            int lineStart = section.lastIndexOf('\n', codeMatcher.start()) + 1;
            int lineEnd = section.indexOf('\n', codeMatcher.start());
            if (lineEnd < 0) lineEnd = section.length();
            String fullLine = section.substring(lineStart, lineEnd).trim();
            if (fullLine.matches("\\d{2}")) {
                codes.add(code);
            }
        }

        // Coletar datas de nascimento (DD/MM/YYYY)
        List<String> dates = new ArrayList<>();
        Pattern datePattern = Pattern.compile("(\\d{2}/\\d{2}/\\d{4})");
        Matcher dateMatcher = datePattern.matcher(section);
        while (dateMatcher.find()) {
            dates.add(dateMatcher.group(1));
        }

        // Coletar CPFs (XXX.XXX.XXX-XX)
        List<String> cpfs = new ArrayList<>();
        Pattern cpfPattern = Pattern.compile("(\\d{3}\\.\\d{3}\\.\\d{3}-\\d{2})");
        Matcher cpfMatcher = cpfPattern.matcher(section);
        while (cpfMatcher.find()) {
            cpfs.add(cpfMatcher.group(1));
        }

        // Coletar nomes: linhas com apenas letras maiúsculas, acentos e espaços (>= 3 chars)
        // Excluir cabeçalhos conhecidos
        java.util.Set<String> SKIP_NAMES = new java.util.HashSet<>(java.util.Arrays.asList(
                "CÓDIGO", "CODIGO", "NOME", "DATA DE NASCIMENTO", "CPF",
                "TOTAL DE DEDUÇÃO COM DEPENDENTES", "TOTAL DE DEDUCAO COM DEPENDENTES",
                "ALIMENTANDOS", "DEPENDENTES", "SEM INFORMAÇÕES", "SEM INFORMACOES"));
        List<String> names = new ArrayList<>();
        Pattern namePattern = Pattern.compile(
                "^([A-ZÁÉÍÓÚÀÈÌÒÙÂÊÎÔÛÃÕÇA-Z][A-ZÁÉÍÓÚÀÈÌÒÙÂÊÎÔÛÃÕÇa-záéíóúàèìòùâêîôûãõç\\s]{2,})$",
                Pattern.MULTILINE | Pattern.UNICODE_CASE);
        Matcher nameMatcher = namePattern.matcher(section);
        while (nameMatcher.find()) {
            String candidate = nameMatcher.group(1).trim();
            String upperName = candidate.toUpperCase();
            if (upperName.contains("CÓDIGO") || upperName.contains("CODIGO")
                    || upperName.contains("NASCIMENTO")) {
                continue;
            }
            if (!SKIP_NAMES.contains(upperName)
                    && !candidate.matches("[\\d\\s.,/-]+")
                    && candidate.length() >= 5) {
                names.add(candidate);
            }
        }

        // Combinar por índice
        int count = codes.size();
        if (count == 0 && !names.isEmpty()) count = names.size(); // fallback se sem códigos
        count = Math.min(count, Math.min(
                Math.max(names.size(), 1),
                Math.min(dates.size() > 0 ? dates.size() : Integer.MAX_VALUE,
                         cpfs.size() > 0 ? cpfs.size() : Integer.MAX_VALUE)));

        for (int i = 0; i < count; i++) {
            String code  = i < codes.size() ? codes.get(i) : null;
            String name  = i < names.size() ? names.get(i) : null;
            String date  = i < dates.size() ? dates.get(i) : null;
            String cpf   = i < cpfs.size()  ? cpfs.get(i)  : null;
            if (name != null || cpf != null) {
                result.add(new DependenteInfo(code, name, date, cpf));
                log.info("👤 Pessoa '{}' extraída: código={}, nome={}, nasc={}, cpf={}",
                        sectionMarker, code, name, date, cpf);
            }
        }

        return result;
    }

    /**
     * Extrai valores do bloco EVOLUÇÃO PATRIMONIAL da página RESUMO.
     * Retorna lista com: [bensAnterior, bensAtual, dividasAnterior, dividasAtual].
     * O bloco tem 4 labels e depois os 4 valores no PDF de duas colunas do IR.
     */
    private List<BigDecimal> extractPatrimonioPositional(String resumoPageText) {
        List<BigDecimal> vals = new ArrayList<>();
        if (resumoPageText == null) return vals;

        String upper = resumoPageText.toUpperCase();
        int idx = upper.indexOf("EVOLU");
        if (idx < 0) idx = upper.indexOf("BENS E DIREITOS");
        if (idx < 0) return vals;

        String section = resumoPageText.substring(idx);
        // Extrair todos os valores monetários grandes (> 1.000,00) deste trecho
        // Os valores de bens tendem a ser > 0, dívidas podem ser 0
        Pattern valPattern = Pattern.compile("([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})");
        Matcher m = valPattern.matcher(section);
        while (m.find() && vals.size() < 4) {
            BigDecimal v = parseMonetaryString(m.group(1));
            if (v != null) vals.add(v);
        }
        log.debug("🏠 Patrimônio posicional extraído: {}", vals);
        return vals;
    }

    /** Linhas do bloco "RENDIMENTOS TRIBUTÁVEIS" do RESUMO, na ordem do PDF. */
    private static class RendimentosTributaveisBreakdown {
        BigDecimal total;
        BigDecimal titularPJ;
        BigDecimal dependentesPJ;
        BigDecimal titularPF;
        BigDecimal dependentesPF;
        BigDecimal acumuladosTitular;
        BigDecimal acumuladosDependentes;
        BigDecimal atividadeRural;
    }

    /**
     * Extração POSICIONAL da seção "RENDIMENTOS TRIBUTÁVEIS" do RESUMO.
     *
     * <p>Em layouts como o exercício 2018 / AC 2017, o iText emite todos os
     * rótulos agrupados e só depois os valores em sequência:</p>
     *
     * <pre>
     * RENDIMENTOS TRIBUTÁVEIS  Recebidos de PJ pelo titular ... Atividade Rural  TOTAL
     * 373.152,82 10.560,00 0,00 0,00 0,00 0,00 0,00
     * 383.712,82
     * </pre>
     *
     * <p>Mapeia os valores por posição: os primeiros são as 7 sub-linhas (na
     * ordem do PDF) e o último é o TOTAL. Só retorna resultado quando a soma das
     * sub-linhas confere com o TOTAL — caso contrário devolve {@code null} para
     * preservar a extração por regex.</p>
     *
     * @return breakdown validado ou {@code null}.
     */
    private RendimentosTributaveisBreakdown extractRendimentosTributaveisBreakdown(String resumoPageText) {
        if (resumoPageText == null) return null;

        String upper = resumoPageText.toUpperCase();
        int start = upper.indexOf("RENDIMENTOS TRIBUT");
        if (start < 0) return null;

        Pattern valPattern = Pattern.compile("([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})");

        // ==========================================
        // ESTRATÉGIA 1 — layout LINHA-A-LINHA (ex.: declaração simplificada)
        //
        // Cada sub-linha é seguida do seu valor e, no fim, o rótulo
        // "TOTAL DE RENDIMENTOS TRIBUTÁVEIS" precede o total. Usamos esse rótulo
        // como separador: valores ANTES dele são as sub-linhas; o primeiro valor
        // DEPOIS dele é o total. Só aceitamos quando a soma confere com o total.
        // ==========================================
        Matcher totalLabel = Pattern.compile("(?i)TOTAL\\s+DE\\s+RENDIMENTOS\\s+TRIBUT").matcher(resumoPageText);
        if (totalLabel.find(start)) {
            List<BigDecimal> subs = new ArrayList<>();
            Matcher ms = valPattern.matcher(resumoPageText.substring(start, totalLabel.start()));
            while (ms.find()) {
                BigDecimal v = parseMonetaryString(ms.group(1));
                if (v != null) subs.add(v);
            }

            String afterLabel = resumoPageText.substring(totalLabel.end(),
                    Math.min(resumoPageText.length(), totalLabel.end() + 200));
            Matcher mt = valPattern.matcher(afterLabel);
            BigDecimal total = mt.find() ? parseMonetaryString(mt.group(1)) : null;

            if (!subs.isEmpty() && total != null && somaConfere(subs, total)) {
                log.info("✅ Breakdown de rendimentos tributáveis por RÓTULO TOTAL (layout linha-a-linha) - total {}", total);
                return buildBreakdown(subs, total);
            }
        }

        // ==========================================
        // ESTRATÉGIA 2 — layout AGRUPADO (rótulos juntos, valores em sequência)
        //
        // O iText emite todos os rótulos e depois todos os valores; o último
        // valor da seção é o TOTAL e os anteriores são as sub-linhas.
        // ==========================================
        int end = upper.indexOf("DEDU", start + "RENDIMENTOS TRIBUT".length());
        String section = (end > start) ? resumoPageText.substring(start, end) : resumoPageText.substring(start);

        Matcher m = valPattern.matcher(section);
        List<BigDecimal> vals = new ArrayList<>();
        while (m.find()) {
            BigDecimal v = parseMonetaryString(m.group(1));
            if (v != null) vals.add(v);
        }
        if (vals.size() < 2) return null;

        BigDecimal total = vals.get(vals.size() - 1);
        List<BigDecimal> subs = vals.subList(0, vals.size() - 1);
        if (!somaConfere(subs, total)) {
            log.warn("⚠️ Breakdown posicional de rendimentos tributáveis descartado (soma != total {}); valores: {}",
                    total, vals);
            return null;
        }
        return buildBreakdown(subs, total);
    }

    /** {@code true} quando a soma das sub-linhas é exatamente igual ao total. */
    private boolean somaConfere(List<BigDecimal> subs, BigDecimal total) {
        BigDecimal soma = BigDecimal.ZERO;
        for (BigDecimal s : subs) {
            soma = soma.add(s);
        }
        return soma.compareTo(total) == 0;
    }

    /** Mapeia as sub-linhas (na ordem do RESUMO) e o total para o breakdown. */
    private RendimentosTributaveisBreakdown buildBreakdown(List<BigDecimal> subs, BigDecimal total) {
        RendimentosTributaveisBreakdown b = new RendimentosTributaveisBreakdown();
        b.total = total;
        b.titularPJ = subAt(subs, 0);
        b.dependentesPJ = subAt(subs, 1);
        b.titularPF = subAt(subs, 2);
        b.dependentesPF = subAt(subs, 3);
        b.acumuladosTitular = subAt(subs, 4);
        b.acumuladosDependentes = subAt(subs, 5);
        b.atividadeRural = subAt(subs, 6);
        return b;
    }

    /** Retorna o valor da posição ou ZERO (linhas omitidas no PDF contam como 0,00). */
    private BigDecimal subAt(List<BigDecimal> subs, int index) {
        return index < subs.size() ? subs.get(index) : BigDecimal.ZERO;
    }

    /**
     * Extrai o valor do campo "Desconto Simplificado" do RESUMO.
     *
     * <p>Regex simples por rótulo casa primeiro com o cabeçalho
     * "TRIBUTAÇÃO UTILIZANDO O DESCONTO SIMPLIFICADO" e associa erroneamente o total
     * de rendimentos. Esta rotina ignora títulos de seção, tenta posição no bloco
     * simplificado e, por fim, deriva {@code rendimentos − base}.</p>
     */
    private BigDecimal extractDescontoSimplificadoResumo(
            String resumoPageText,
            BigDecimal rendimentosTributaveis,
            BigDecimal baseCalculoImposto) {

        BigDecimal fromLabel = extractDescontoSimplificadoRotulo(resumoPageText);
        if (isDescontoSimplificadoPlausivel(fromLabel, rendimentosTributaveis)) {
            return fromLabel;
        }

        BigDecimal positional = extractDescontoSimplificadoPosicional(
                resumoPageText, rendimentosTributaveis, baseCalculoImposto);
        if (isDescontoSimplificadoPlausivel(positional, rendimentosTributaveis)) {
            log.info("✅ Desconto simplificado extraído por POSIÇÃO: {}", positional);
            return positional;
        }

        if (rendimentosTributaveis != null && baseCalculoImposto != null) {
            BigDecimal derived = rendimentosTributaveis.subtract(baseCalculoImposto);
            if (isDescontoSimplificadoPlausivel(derived, rendimentosTributaveis)) {
                log.info("✅ Desconto simplificado derivado (rendimentos − base): {}", derived);
                return derived;
            }
        }

        if (fromLabel != null && !isDescontoSimplificadoPlausivel(fromLabel, rendimentosTributaveis)) {
            log.warn("⚠️ Desconto simplificado descartado (valor {} inconsistente com rendimentos {})",
                    fromLabel, rendimentosTributaveis);
        }
        return null;
    }

    private boolean isDescontoSimplificadoPlausivel(BigDecimal desconto, BigDecimal rendimentos) {
        if (desconto == null || desconto.compareTo(BigDecimal.ZERO) <= 0) {
            return false;
        }
        if (rendimentos == null) {
            return true;
        }
        return desconto.compareTo(rendimentos) < 0;
    }

    /** Campo "Desconto Simplificado" — ignora cabeçalho e título da seção. */
    private BigDecimal extractDescontoSimplificadoRotulo(String resumoPageText) {
        if (resumoPageText == null) {
            return null;
        }

        Pattern labelPattern = Pattern.compile("(?i)desconto\\s+simplificado");
        Pattern valPattern = Pattern.compile("([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})");
        Matcher labelMatcher = labelPattern.matcher(resumoPageText);

        BigDecimal best = null;
        while (labelMatcher.find()) {
            int pos = labelMatcher.start();
            String before = resumoPageText.substring(Math.max(0, pos - 40), pos).toUpperCase();
            if (before.contains("UTILIZANDO O ") || before.contains(" E DESCONTO")) {
                continue;
            }
            String after = resumoPageText.substring(
                    labelMatcher.end(), Math.min(resumoPageText.length(), labelMatcher.end() + 300));
            Matcher valueMatcher = valPattern.matcher(after);
            if (valueMatcher.find()) {
                best = parseMonetaryString(valueMatcher.group(1));
            }
        }
        return best;
    }

    /**
     * No bloco simplificado do RESUMO, os valores após o TOTAL de rendimentos seguem a ordem:
     * desconto simplificado, base, imposto devido, …
     */
    private BigDecimal extractDescontoSimplificadoPosicional(
            String resumoPageText,
            BigDecimal rendimentosTributaveis,
            BigDecimal baseCalculoImposto) {
        if (resumoPageText == null || rendimentosTributaveis == null) {
            return null;
        }

        String upper = resumoPageText.toUpperCase();
        int start = upper.indexOf("RENDIMENTOS TRIBUT");
        if (start < 0) {
            return null;
        }

        int impostoPago = upper.indexOf("IMPOSTO PAGO", start);
        int dedu = upper.indexOf("DEDU", start + 20);
        int end = resumoPageText.length();
        if (impostoPago > start) {
            end = Math.min(end, impostoPago);
        }
        if (dedu > start) {
            end = Math.min(end, dedu);
        }

        String section = resumoPageText.substring(start, end);
        Pattern valPattern = Pattern.compile("([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})");
        Matcher m = valPattern.matcher(section);
        List<BigDecimal> vals = new ArrayList<>();
        while (m.find()) {
            BigDecimal v = parseMonetaryString(m.group(1));
            if (v != null) {
                vals.add(v);
            }
        }

        if (baseCalculoImposto != null) {
            for (int i = 0; i < vals.size() - 1; i++) {
                BigDecimal candidato = vals.get(i);
                BigDecimal baseSeguinte = vals.get(i + 1);
                if (rendimentosTributaveis.subtract(candidato).compareTo(baseSeguinte) == 0
                        && baseSeguinte.compareTo(baseCalculoImposto) == 0) {
                    return candidato;
                }
            }
        }

        for (int j = vals.size() - 1; j >= 0; j--) {
            if (vals.get(j).compareTo(rendimentosTributaveis) == 0 && j + 1 < vals.size()) {
                return vals.get(j + 1);
            }
        }
        return null;
    }

    /**
     * Corrige o TOTAL de deduções quando o regex casa com o cabeçalho "DEDUÇÕES LEGAIS"
     * e associa erroneamente o total de rendimentos.
     */
    /**
     * Corrige campos do bloco IMPOSTO DEVIDO quando o iText emite rótulos e valores
     * desalinhados (valores antes do rótulo ou vazamento de coluna).
     */
    private record CamposImpostoDevidoCorrigidos(
            BigDecimal baseCalculoImposto,
            BigDecimal deducaoIncentivo,
            BigDecimal impostoDevidoI,
            BigDecimal saldoImpostoPagar) {
    }

    private CamposImpostoDevidoCorrigidos corrigirCamposImpostoDevidoResumo(
            String resumoPageText,
            String tipoTributacao,
            BigDecimal baseCalculoExtraido,
            BigDecimal impostoDevido,
            BigDecimal deducaoIncentivoExtraido,
            BigDecimal impostoDevidoIExtraido,
            BigDecimal impostoDevidoRRA,
            BigDecimal impostoDevidoLei14754,
            BigDecimal contribuicaoPrevEmpregadorDomestico,
            BigDecimal impostoDevidoII,
            BigDecimal saldoImpostoPagarExtraido,
            BigDecimal totalImpostoDevido,
            BigDecimal rendimentosTributaveis,
            BigDecimal deducoesTotal,
            BigDecimal descontoSimplificado) {

        BigDecimal base = baseCalculoExtraido;
        BigDecimal deducaoIncentivo = deducaoIncentivoExtraido;
        BigDecimal impostoDevidoI = impostoDevidoIExtraido;
        BigDecimal saldoPagar = saldoImpostoPagarExtraido;

        if ("COMPLETO".equals(tipoTributacao)
                && rendimentosTributaveis != null
                && deducoesTotal != null) {
            BigDecimal baseDerivada = rendimentosTributaveis.subtract(deducoesTotal)
                    .setScale(2, java.math.RoundingMode.HALF_UP);
            if (isBaseCalculoPlausivel(baseDerivada, rendimentosTributaveis)) {
                if (base == null || base.compareTo(baseDerivada) != 0) {
                    log.info("✅ Base de cálculo derivada (rendimentos − deduções): {}", baseDerivada);
                }
                base = baseDerivada;
            }
        } else if ("SIMPLIFICADO".equals(tipoTributacao)
                && rendimentosTributaveis != null
                && descontoSimplificado != null) {
            BigDecimal baseDerivada = rendimentosTributaveis.subtract(descontoSimplificado)
                    .setScale(2, java.math.RoundingMode.HALF_UP);
            if (isBaseCalculoPlausivel(baseDerivada, rendimentosTributaveis)) {
                if (base == null || base.compareTo(baseDerivada) != 0) {
                    log.info("✅ Base de cálculo derivada (rendimentos − desconto simplificado): {}", baseDerivada);
                }
                base = baseDerivada;
            }
        }

        if (base == null || !isBaseCalculoPlausivel(base, rendimentosTributaveis)) {
            BigDecimal baseAntesRotulo = extractValorMonetarioAntesRotulo(
                    resumoPageText, "base de cálculo do imposto");
            if (baseAntesRotulo != null && isBaseCalculoPlausivel(baseAntesRotulo, rendimentosTributaveis)) {
                log.info("✅ Base de cálculo extraída antes do rótulo: {}", baseAntesRotulo);
                base = baseAntesRotulo;
            }
        }

        BigDecimal deducaoAntesRotulo = extractValorMonetarioAntesRotulo(
                resumoPageText, "dedução de incentivo");
        // Não sobrescrever valor positivo do regex com 0,00 residual da coluna anterior
        // (layout 2017: "Imposto devido / 0,00 / Imposto devido I / Dedução de incentivo").
        // Tampouco copiar "Total do imposto devido" que o iText emite imediatamente
        // antes do rótulo (Helena 2023: 8.514,83 no lugar de 543,48).
        boolean antesRotuloNaoEImposto = deducaoAntesRotulo != null
                && (impostoDevido == null || deducaoAntesRotulo.compareTo(impostoDevido) != 0)
                && (totalImpostoDevido == null || deducaoAntesRotulo.compareTo(totalImpostoDevido) != 0)
                && (impostoDevidoI == null || deducaoAntesRotulo.compareTo(impostoDevidoI) != 0)
                && !isCopiaContribuicaoDomestico(deducaoAntesRotulo, contribuicaoPrevEmpregadorDomestico);
        if (nvlBigDecimal(deducaoIncentivo).compareTo(BigDecimal.ZERO) == 0
                && deducaoAntesRotulo != null
                && deducaoAntesRotulo.compareTo(BigDecimal.ZERO) > 0
                && antesRotuloNaoEImposto) {
            deducaoIncentivo = deducaoAntesRotulo;
        } else if (deducaoIncentivo != null
                && impostoDevido != null
                && deducaoIncentivo.compareTo(impostoDevido) == 0) {
            log.warn("⚠️ Dedução de incentivo corrigida (duplicata do Imposto devido): 0,00");
            deducaoIncentivo = BigDecimal.ZERO;
        }
        if (nvlBigDecimal(deducaoIncentivo).compareTo(BigDecimal.ZERO) > 0
                && ((totalImpostoDevido != null && withinOneCent(deducaoIncentivo, totalImpostoDevido))
                        || (impostoDevidoI != null && withinOneCent(deducaoIncentivo, impostoDevidoI)))) {
            log.warn("⚠️ Dedução de incentivo descartada (igual ao total/I): {}", deducaoIncentivo);
            deducaoIncentivo = BigDecimal.ZERO;
        }

        impostoDevidoI = sanitizarImpostoDevidoI(
                impostoDevidoI, impostoDevido, deducaoIncentivo, impostoDevidoRRA,
                impostoDevidoLei14754,
                contribuicaoPrevEmpregadorDomestico, impostoDevidoII, totalImpostoDevido);

        // Se total ≈ imposto devido, não há dedução de incentivo real — não inventar a partir de I errado.
        if (impostoDevido != null && totalImpostoDevido != null
                && withinOneCent(impostoDevido, totalImpostoDevido)) {
            if (nvlBigDecimal(deducaoIncentivo).compareTo(BigDecimal.ZERO) > 0) {
                log.warn("⚠️ Dedução de incentivo descartada (total ≈ imposto devido): era {}", deducaoIncentivo);
            }
            deducaoIncentivo = BigDecimal.ZERO;
            BigDecimal extras = nvlBigDecimal(impostoDevidoRRA).add(nvlBigDecimal(impostoDevidoLei14754));
            BigDecimal impostoIEsperado = totalImpostoDevido.subtract(extras).setScale(2, RoundingMode.HALF_UP);
            if (impostoDevidoI == null || !withinOneCent(impostoDevidoI, impostoIEsperado)) {
                log.info("✅ Imposto devido I alinhado ao total − RRA − Lei 14.754: {}", impostoIEsperado);
                impostoDevidoI = impostoIEsperado;
            }
        } else {
            // Reconstrução aritmética para layouts com colunas embaralhadas: quando a dedução
            // de incentivo não foi capturada (0) mas o imposto devido bruto supera o total,
            // deriva deducaoIncentivo = impostoDevido − (total − RRA − Lei14.754)
            // e impostoDevidoI = total − RRA − Lei14.754.
            // Ex.: doações ECA/Idoso que abatem o "Total do imposto devido".
            // II igual ao total (cópia de I sem INSS doméstico) não bloqueia a derivação — Ilka 2017.
            // Alice 2016: devido − total = INSS doméstico (I − II), não incentivo.
            boolean iiNaoBloqueia = impostoDevidoII == null
                    || impostoDevidoII.compareTo(BigDecimal.ZERO) == 0
                    || (totalImpostoDevido != null && withinOneCent(impostoDevidoII, totalImpostoDevido));
            if (impostoDevido != null && totalImpostoDevido != null && iiNaoBloqueia) {
                BigDecimal extras = nvlBigDecimal(impostoDevidoRRA).add(nvlBigDecimal(impostoDevidoLei14754));
                BigDecimal impostoIDerivado = totalImpostoDevido.subtract(extras);
                BigDecimal incentivoDerivado = impostoDevido.subtract(impostoIDerivado);
                boolean plausivel = incentivoDerivado.compareTo(BigDecimal.ZERO) > 0
                        && incentivoDerivado.compareTo(impostoDevido) < 0
                        && !isCopiaContribuicaoDomestico(incentivoDerivado, contribuicaoPrevEmpregadorDomestico);
                if (plausivel && nvlBigDecimal(deducaoIncentivo).compareTo(BigDecimal.ZERO) == 0) {
                    deducaoIncentivo = incentivoDerivado.setScale(2, RoundingMode.HALF_UP);
                    impostoDevidoI = impostoIDerivado.setScale(2, RoundingMode.HALF_UP);
                    log.info("✅ Dedução de incentivo derivada (impostoDevido − total): {}", deducaoIncentivo);
                }
            }

            // Derivação via impostoDevido e impostoDevidoI somente se I for consistente com
            // total − RRA − Lei 14.754 (evita inventar dedução quando I capturou "Imposto a restituir").
            if (impostoDevido != null && impostoDevidoI != null
                    && nvlBigDecimal(deducaoIncentivo).compareTo(BigDecimal.ZERO) == 0
                    && isImpostoDevidoIConsistenteComTotal(
                            impostoDevidoI, totalImpostoDevido, impostoDevidoRRA, impostoDevidoLei14754)) {
                BigDecimal incentivoDerivado = impostoDevido.subtract(impostoDevidoI);
                if (incentivoDerivado.compareTo(BigDecimal.ZERO) > 0
                        && incentivoDerivado.compareTo(impostoDevido) < 0
                        && !isCopiaContribuicaoDomestico(incentivoDerivado, contribuicaoPrevEmpregadorDomestico)) {
                    deducaoIncentivo = incentivoDerivado.setScale(2, RoundingMode.HALF_UP);
                    log.info("✅ Dedução de incentivo derivada (impostoDevido − impostoDevidoI): {}", deducaoIncentivo);
                }
            }
        }

        if (isCopiaContribuicaoDomestico(deducaoIncentivo, contribuicaoPrevEmpregadorDomestico)) {
            log.warn("⚠️ Dedução de incentivo descartada (cópia do INSS doméstico): {}", deducaoIncentivo);
            deducaoIncentivo = BigDecimal.ZERO;
        }

        BigDecimal saldoInline = extractValorMonetario(resumoPageText, SALDO_IMPOSTO_PAGAR_PATTERN);
        if (saldoInline != null) {
            saldoPagar = saldoInline;
        }

        return new CamposImpostoDevidoCorrigidos(base, deducaoIncentivo, impostoDevidoI, saldoPagar);
    }

    /** Alice 2016: devido − total = Contribuição Prev. Empregador Doméstico, não incentivo. */
    private boolean isCopiaContribuicaoDomestico(BigDecimal valor, BigDecimal contribuicaoDomestico) {
        return nvlBigDecimal(contribuicaoDomestico).compareTo(BigDecimal.ZERO) > 0
                && valor != null
                && withinOneCent(valor, contribuicaoDomestico);
    }

    private boolean isBaseCalculoPlausivel(BigDecimal base, BigDecimal rendimentos) {
        if (base == null || base.compareTo(BigDecimal.ZERO) < 0) {
            return false;
        }
        if (rendimentos == null) {
            return true;
        }
        return base.compareTo(rendimentos) < 0;
    }

    /**
     * No RESUMO IRPF, o iText frequentemente emite o valor monetário na linha
     * imediatamente anterior ao rótulo (layout de duas colunas).
     */
    private BigDecimal extractValorMonetarioAntesRotulo(String text, String rotulo) {
        if (text == null || rotulo == null || rotulo.isBlank()) {
            return null;
        }
        Pattern rotuloPattern = Pattern.compile("(?i)" + Pattern.quote(rotulo));
        Matcher matcher = rotuloPattern.matcher(text);
        if (!matcher.find()) {
            return null;
        }
        String before = text.substring(Math.max(0, matcher.start() - 120), matcher.start());
        Pattern valPattern = Pattern.compile("([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})");
        Matcher valueMatcher = valPattern.matcher(before);
        BigDecimal last = null;
        while (valueMatcher.find()) {
            last = parseMonetaryString(valueMatcher.group(1));
        }
        return last;
    }

    /**
     * Extrai Imposto devido I: valor na mesma linha do rótulo, ou imediatamente antes
     * (layout de duas colunas). Não usa {@code [\\s\\S]*?} para não capturar
     * "IMPOSTO A RESTITUIR".
     */
    private BigDecimal extractImpostoDevidoI(String resumoPageText) {
        BigDecimal sameLine = extractValorMonetario(resumoPageText, IMPOSTO_DEVIDO_I_PATTERN);
        if (nvlBigDecimal(sameLine).compareTo(BigDecimal.ZERO) > 0) {
            return sameLine;
        }
        BigDecimal nextLine = extractValorMonetario(resumoPageText, IMPOSTO_DEVIDO_I_NEXT_LINE_PATTERN);
        if (nvlBigDecimal(nextLine).compareTo(BigDecimal.ZERO) > 0) {
            log.info("✅ Imposto devido I extraído na linha seguinte: {}", nextLine);
            return nextLine;
        }
        BigDecimal beforeLabel = extractValorMonetarioAntesRotulo(resumoPageText, "Imposto devido I");
        if (nvlBigDecimal(beforeLabel).compareTo(BigDecimal.ZERO) > 0) {
            log.info("✅ Imposto devido I extraído antes do rótulo: {}", beforeLabel);
            return beforeLabel;
        }
        return sameLine != null ? sameLine : nextLine;
    }

    private static boolean withinOneCent(BigDecimal a, BigDecimal b) {
        if (a == null || b == null) {
            return false;
        }
        return a.subtract(b).abs().compareTo(new BigDecimal("0.01")) <= 0;
    }

    /**
     * Imposto devido I só pode alimentar a derivação de dedução se coincidir com total − RRA.
     */
    private boolean isImpostoDevidoIConsistenteComTotal(
            BigDecimal impostoDevidoI,
            BigDecimal totalImpostoDevido,
            BigDecimal impostoDevidoRRA,
            BigDecimal impostoDevidoLei14754) {
        if (impostoDevidoI == null || totalImpostoDevido == null) {
            return false;
        }
        BigDecimal extras = nvlBigDecimal(impostoDevidoRRA).add(nvlBigDecimal(impostoDevidoLei14754));
        BigDecimal esperado = totalImpostoDevido.subtract(extras);
        return withinOneCent(impostoDevidoI, esperado);
    }

    /**
     * O valor lido é o Imposto a restituir colado na coluna errada quando o total
     * do imposto devido é outro número positivo.
     */
    private boolean valorCopiadoDoImpostoARestituir(
            BigDecimal valor,
            BigDecimal impostoRestituir,
            BigDecimal totalImpostoDevido) {
        if (valor == null || impostoRestituir == null || totalImpostoDevido == null) {
            return false;
        }
        if (impostoRestituir.compareTo(BigDecimal.ZERO) <= 0) {
            return false;
        }
        if (withinOneCent(impostoRestituir, totalImpostoDevido)) {
            return false;
        }
        return withinOneCent(valor, impostoRestituir);
    }

    /**
     * Anula Imposto devido I quando o regex captura o mesmo valor de Imposto devido
     * por vazamento de coluna (sem INSS doméstico, RRA ou dedução de incentivo).
     */
    private BigDecimal sanitizarImpostoDevidoI(
            BigDecimal impostoDevidoI,
            BigDecimal impostoDevido,
            BigDecimal deducaoIncentivo,
            BigDecimal impostoDevidoRRA,
            BigDecimal impostoDevidoLei14754,
            BigDecimal contribuicaoPrevEmpregadorDomestico,
            BigDecimal impostoDevidoII,
            BigDecimal totalImpostoDevido) {
        if (impostoDevidoI == null || impostoDevido == null) {
            return impostoDevidoI;
        }
        if (impostoDevidoI.compareTo(impostoDevido) != 0) {
            return impostoDevidoI;
        }
        // Só zera quando o total do imposto devido coincide com o imposto devido bruto
        // (layout 2024+ em que a linha I fica 0,00 apesar do vazamento de coluna).
        if (totalImpostoDevido == null || totalImpostoDevido.compareTo(impostoDevido) != 0) {
            return impostoDevidoI;
        }
        if (nvlBigDecimal(deducaoIncentivo).compareTo(BigDecimal.ZERO) > 0) {
            return impostoDevidoI;
        }
        if (nvlBigDecimal(impostoDevidoRRA).compareTo(BigDecimal.ZERO) > 0) {
            return impostoDevidoI;
        }
        if (nvlBigDecimal(impostoDevidoLei14754).compareTo(BigDecimal.ZERO) > 0) {
            return impostoDevidoI;
        }
        if (nvlBigDecimal(contribuicaoPrevEmpregadorDomestico).compareTo(BigDecimal.ZERO) > 0) {
            return impostoDevidoI;
        }
        if (impostoDevidoII != null && impostoDevidoII.compareTo(BigDecimal.ZERO) > 0) {
            return impostoDevidoI;
        }
        log.warn("⚠️ Imposto devido I descartado (duplicata de layout; total = imposto devido): {}", impostoDevidoI);
        return BigDecimal.ZERO;
    }

    private BigDecimal corrigirDeducoesTotalResumo(
            String resumoPageText,
            BigDecimal deducoesExtraido,
            BigDecimal rendimentosTributaveis,
            BigDecimal baseCalculoImposto,
            BigDecimal prevOficial,
            BigDecimal prevOficialRra,
            BigDecimal prevCompl,
            BigDecimal dependentes,
            BigDecimal instrucao,
            BigDecimal medicas,
            BigDecimal pensaoJudicial,
            BigDecimal pensaoEscritura,
            BigDecimal pensaoRra,
            BigDecimal livroCaixa) {

        BigDecimal somaLinhas = somarLinhasDeducoesResumo(
                prevOficial, prevOficialRra, prevCompl, dependentes, instrucao, medicas,
                pensaoJudicial, pensaoEscritura, pensaoRra, livroCaixa);

        if (somaLinhas.compareTo(BigDecimal.ZERO) > 0
                && isDeducoesTotalPlausivel(somaLinhas, rendimentosTributaveis)) {
            if (deducoesExtraido != null && deducoesExtraido.compareTo(somaLinhas) != 0) {
                log.warn("⚠️ Total deduções corrigido pela soma das linhas: {} -> {}", deducoesExtraido, somaLinhas);
            }
            return somaLinhas;
        }

        if (isDeducoesTotalPlausivel(deducoesExtraido, rendimentosTributaveis)) {
            return deducoesExtraido;
        }

        BigDecimal positional = extractDeducoesTotalPosicional(
                resumoPageText, rendimentosTributaveis, baseCalculoImposto);
        if (isDeducoesTotalPlausivel(positional, rendimentosTributaveis)) {
            log.info("✅ Total deduções extraído por POSIÇÃO: {}", positional);
            return positional;
        }

        if (rendimentosTributaveis != null && baseCalculoImposto != null) {
            BigDecimal derived = rendimentosTributaveis.subtract(baseCalculoImposto);
            if (isDeducoesTotalPlausivel(derived, rendimentosTributaveis)) {
                log.info("✅ Total deduções derivado (rendimentos − base): {}", derived);
                return derived;
            }
        }

        if (deducoesExtraido != null && !isDeducoesTotalPlausivel(deducoesExtraido, rendimentosTributaveis)) {
            log.warn("⚠️ Total deduções descartado (valor {} inconsistente com rendimentos {})",
                    deducoesExtraido, rendimentosTributaveis);
        }
        return isDeducoesTotalPlausivel(deducoesExtraido, rendimentosTributaveis) ? deducoesExtraido : null;
    }

    private BigDecimal somarLinhasDeducoesResumo(
            BigDecimal prevOficial,
            BigDecimal prevOficialRra,
            BigDecimal prevCompl,
            BigDecimal dependentes,
            BigDecimal instrucao,
            BigDecimal medicas,
            BigDecimal pensaoJudicial,
            BigDecimal pensaoEscritura,
            BigDecimal pensaoRra,
            BigDecimal livroCaixa) {
        return nvlBigDecimal(prevOficial)
                .add(nvlBigDecimal(prevOficialRra))
                .add(nvlBigDecimal(prevCompl))
                .add(nvlBigDecimal(dependentes))
                .add(nvlBigDecimal(instrucao))
                .add(nvlBigDecimal(medicas))
                .add(nvlBigDecimal(pensaoJudicial))
                .add(nvlBigDecimal(pensaoEscritura))
                .add(nvlBigDecimal(pensaoRra))
                .add(nvlBigDecimal(livroCaixa))
                .setScale(2, java.math.RoundingMode.HALF_UP);
    }

    private boolean isDeducoesTotalPlausivel(BigDecimal deducoes, BigDecimal rendimentos) {
        if (deducoes == null || deducoes.compareTo(BigDecimal.ZERO) < 0) {
            return false;
        }
        if (rendimentos == null) {
            return true;
        }
        return deducoes.compareTo(rendimentos) < 0;
    }

    private BigDecimal extractDeducoesTotalPosicional(
            String resumoPageText,
            BigDecimal rendimentosTributaveis,
            BigDecimal baseCalculoImposto) {
        if (resumoPageText == null) {
            return null;
        }

        String upper = resumoPageText.toUpperCase();
        int start = upper.indexOf("DEDU");
        if (start < 0) {
            return null;
        }
        // Ignora cabeçalho "TRIBUTAÇÃO ... DEDUÇÕES LEGAIS"
        String beforeStart = upper.substring(Math.max(0, start - 30), start);
        if (beforeStart.contains("UTILIZANDO AS ") || beforeStart.contains("TRIBUT")) {
            int next = upper.indexOf("DEDU", start + 4);
            if (next > start) {
                start = next;
            }
        }

        int impostoDevido = upper.indexOf("IMPOSTO DEVIDO", start);
        int baseCalculo = upper.indexOf("BASE DE C", start);
        int end = resumoPageText.length();
        if (impostoDevido > start) {
            end = Math.min(end, impostoDevido);
        }
        if (baseCalculo > start) {
            end = Math.min(end, baseCalculo);
        }

        String section = resumoPageText.substring(start, end);
        Pattern valPattern = Pattern.compile("([\\d]{1,3}(?:[.]\\d{3})*,\\d{2})");
        Matcher m = valPattern.matcher(section);
        List<BigDecimal> vals = new ArrayList<>();
        while (m.find()) {
            BigDecimal v = parseMonetaryString(m.group(1));
            if (v != null) {
                vals.add(v);
            }
        }
        if (vals.isEmpty()) {
            return null;
        }

        if (baseCalculoImposto != null) {
            for (int i = vals.size() - 1; i >= 0; i--) {
                BigDecimal candidato = vals.get(i);
                if (rendimentosTributaveis != null
                        && rendimentosTributaveis.subtract(candidato).compareTo(baseCalculoImposto) == 0) {
                    return candidato;
                }
            }
        }

        return vals.get(vals.size() - 1);
    }

    private BigDecimal nvlBigDecimal(BigDecimal v) {
        return v != null ? v : BigDecimal.ZERO;
    }

    /**
     * Anula Imposto devido II quando o regex captura erroneamente o mesmo valor de Imposto devido I
     * em declarações sem crédito de INSS doméstico.
     */
    private BigDecimal sanitizarImpostoDevidoII(
            BigDecimal impostoDevidoII,
            BigDecimal impostoDevidoI,
            BigDecimal contribuicaoPrevEmpregadorDomestico) {
        if (impostoDevidoII == null) {
            return null;
        }
        BigDecimal inss = nvlBigDecimal(contribuicaoPrevEmpregadorDomestico);
        if (inss.compareTo(BigDecimal.ZERO) > 0) {
            return impostoDevidoII;
        }
        if (impostoDevidoI != null && impostoDevidoII.compareTo(impostoDevidoI) == 0) {
            log.warn("⚠️ Imposto devido II descartado (igual ao Imposto devido I sem INSS doméstico): {}", impostoDevidoII);
            return null;
        }
        return impostoDevidoII;
    }

    /**
     * Extrai uma string usando um padrão regex.
     */
    private String extractString(String text, Pattern pattern) {
        if (text == null)
            return null;
        Matcher matcher = pattern.matcher(text);
        if (matcher.find()) {
            String result = matcher.group(1).trim();
            log.debug("✅ Extraído '{}' com padrão {}", result,
                    pattern.pattern().substring(0, Math.min(50, pattern.pattern().length())));
            return result;
        }
        return null;
    }

    /**
     * Extrai um valor monetário (BigDecimal) usando um padrão regex.
     * Converte formato brasileiro (1.234,56) para BigDecimal.
     */
    private BigDecimal extractValorMonetario(String text, Pattern pattern) {
        if (text == null)
            return null;

        Matcher matcher = pattern.matcher(text);
        if (matcher.find()) {
            // Procura o primeiro grupo que contém um valor
            String valorStr = null;
            for (int i = 1; i <= matcher.groupCount(); i++) {
                if (matcher.group(i) != null && matcher.group(i).matches("[\\d.,]+")) {
                    valorStr = matcher.group(i);
                    break;
                }
            }

            if (valorStr != null) {
                try {
                    // Converte formato brasileiro para padrão numérico
                    String valorNormalizado = valorStr.replace(".", "").replace(",", ".");
                    BigDecimal valor = new BigDecimal(valorNormalizado);
                    log.debug("💵 Valor extraído: {} -> {}", valorStr, valor);
                    return valor;
                } catch (NumberFormatException e) {
                    log.warn("⚠️ Erro ao converter valor: {}", valorStr);
                }
            }
        }
        return null;
    }
}

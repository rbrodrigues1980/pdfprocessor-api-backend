package br.com.verticelabs.pdfprocessor.domain.model;

/**
 * Campos do espelho IRPF. {@code editavel=true} aceita override manual;
 * {@code editavel=false} é calculado no preview/Excel.
 */
public enum CampoAjusteIrpf {
    RENDIMENTOS_PJ_TITULAR(AreaCampoAjusteIrpf.RENDIMENTOS_TRIBUTAVEIS,
            "Recebidos de Pessoa Jurídica pelo titular", true),
    RENDIMENTOS_PJ_DEPENDENTES(AreaCampoAjusteIrpf.RENDIMENTOS_TRIBUTAVEIS,
            "Recebidos de Pessoa Jurídica pelos dependentes", true),
    RENDIMENTOS_PF_TITULAR(AreaCampoAjusteIrpf.RENDIMENTOS_TRIBUTAVEIS,
            "Recebidos de Pessoa Física/Exterior pelo titular", true),
    RENDIMENTOS_PF_DEPENDENTES(AreaCampoAjusteIrpf.RENDIMENTOS_TRIBUTAVEIS,
            "Recebidos de Pessoa Física/Exterior pelos dependentes", true),
    RENDIMENTOS_ACUMULADOS_TITULAR(AreaCampoAjusteIrpf.RENDIMENTOS_TRIBUTAVEIS,
            "Recebidos acumuladamente pelo titular", true),
    RENDIMENTOS_ACUMULADOS_DEPENDENTES(AreaCampoAjusteIrpf.RENDIMENTOS_TRIBUTAVEIS,
            "Recebidos acumuladamente pelos dependentes", true),
    RESULTADO_ATIVIDADE_RURAL(AreaCampoAjusteIrpf.RENDIMENTOS_TRIBUTAVEIS,
            "Resultado tributável da Atividade Rural", true),
    /** Só Simulação: soma no TOTAL tributável; UI oculta no Entregue. */
    RENDIMENTOS_EXIG_SUSPENSA_DEPOSITO(AreaCampoAjusteIrpf.RENDIMENTOS_TRIBUTAVEIS,
            "Rendimentos com Exigibilidade Suspensa e IR Depositado Judicialmente/deduzido na Declaração de Ajuste Anual",
            true),
    TOTAL_RENDIMENTOS(AreaCampoAjusteIrpf.RENDIMENTOS_TRIBUTAVEIS,
            "TOTAL DE RENDIMENTOS TRIBUTÁVEIS", false),

    PREV_OFICIAL_PUBLICA(AreaCampoAjusteIrpf.DEDUCOES,
            "Contribuição à previdência oficial e à previdência complementar pública (até o limite do patrocinador)", true),
    PREV_OFICIAL_RRA(AreaCampoAjusteIrpf.DEDUCOES,
            "Contribuição à previdência oficial (Rendimentos recebidos acumuladamente)", true),
    PREV_COMPLEMENTAR(AreaCampoAjusteIrpf.DEDUCOES,
            "Contribuição à previdência complementar (acima do limite do patrocinador) ou privada, a Fapi", true),
    DEDUCAO_DEPENDENTES(AreaCampoAjusteIrpf.DEDUCOES, "Dependentes", true),
    DESPESAS_INSTRUCAO(AreaCampoAjusteIrpf.DEDUCOES, "Despesas com instrução", true),
    DESPESAS_MEDICAS(AreaCampoAjusteIrpf.DEDUCOES, "Despesas médicas", true),
    PENSAO_JUDICIAL(AreaCampoAjusteIrpf.DEDUCOES, "Pensão alimentícia judicial", true),
    PENSAO_ESCRITURA(AreaCampoAjusteIrpf.DEDUCOES, "Pensão alimentícia por escritura pública", true),
    PENSAO_JUDICIAL_RRA(AreaCampoAjusteIrpf.DEDUCOES,
            "Pensão alimentícia judicial (Rendimentos recebidos acumuladamente)", true),
    LIVRO_CAIXA(AreaCampoAjusteIrpf.DEDUCOES, "Livro caixa", true),
    DESCONTO_SIMPLIFICADO(AreaCampoAjusteIrpf.DEDUCOES, "Desconto simplificado", true),
    TOTAL_DEDUCOES(AreaCampoAjusteIrpf.DEDUCOES, "TOTAL DE DEDUÇÕES", false),

    BASE_CALCULO(AreaCampoAjusteIrpf.IMPOSTO_DEVIDO, "Base de cálculo do Imposto", false),
    IMPOSTO_DEVIDO(AreaCampoAjusteIrpf.IMPOSTO_DEVIDO, "Imposto devido", false),
    DEDUCAO_INCENTIVO(AreaCampoAjusteIrpf.IMPOSTO_DEVIDO, "Dedução de incentivo", true),
    IMPOSTO_DEVIDO_I(AreaCampoAjusteIrpf.IMPOSTO_DEVIDO, "Imposto devido I", false),
    PREV_EMPREGADOR_DOMESTICO(AreaCampoAjusteIrpf.IMPOSTO_DEVIDO,
            "Contribuição Prev. Empregador Doméstico", true),
    IMPOSTO_DEVIDO_II(AreaCampoAjusteIrpf.IMPOSTO_DEVIDO, "Imposto devido II", false),
    IMPOSTO_DEVIDO_RRA(AreaCampoAjusteIrpf.IMPOSTO_DEVIDO, "Imposto devido RRA", true),
    IMPOSTO_LEI_14754(AreaCampoAjusteIrpf.IMPOSTO_DEVIDO, "Imposto Lei 14.754/2023", true),
    ALIQUOTA_EFETIVA(AreaCampoAjusteIrpf.IMPOSTO_DEVIDO, "Aliquota efetiva (%)", false),
    TOTAL_IMPOSTO_DEVIDO(AreaCampoAjusteIrpf.IMPOSTO_DEVIDO, "Total do imposto devido", false),

    IRRF_TITULAR(AreaCampoAjusteIrpf.IMPOSTO_PAGO, "Imposto retido na fonte do titular", true),
    IRRF_DEPENDENTES(AreaCampoAjusteIrpf.IMPOSTO_PAGO, "Imp. retido na fonte dos dependentes", true),
    CARNE_LEAO_TITULAR(AreaCampoAjusteIrpf.IMPOSTO_PAGO, "Carnê-Leão do titular", true),
    CARNE_LEAO_DEPENDENTES(AreaCampoAjusteIrpf.IMPOSTO_PAGO, "Carnê-Leão dos dependentes", true),
    IMPOSTO_COMPLEMENTAR(AreaCampoAjusteIrpf.IMPOSTO_PAGO, "Imposto complementar", true),
    IMPOSTO_PAGO_EXTERIOR(AreaCampoAjusteIrpf.IMPOSTO_PAGO, "Imposto pago no exterior", true),
    IRRF_LEI_11033(AreaCampoAjusteIrpf.IMPOSTO_PAGO, "Imposto retido na fonte (Lei nº 11.033/2004)", true),
    IRRF_RRA(AreaCampoAjusteIrpf.IMPOSTO_PAGO, "Imposto retido RRA", true),
    IMPOSTO_DEPOSITO_JUDICIAL_CIVEL(AreaCampoAjusteIrpf.IMPOSTO_PAGO,
            "Imposto Recolhido Através de Depósito Judicial Processo Cível", true),
    TOTAL_IMPOSTO_PAGO(AreaCampoAjusteIrpf.IMPOSTO_PAGO, "Total do imposto pago", false),

    IMPOSTO_A_RESTITUIR(AreaCampoAjusteIrpf.RESULTADO, "IMPOSTO A RESTITUIR", false),
    SALDO_IMPOSTO_A_PAGAR(AreaCampoAjusteIrpf.RESULTADO, "SALDO IMPOSTO A PAGAR", false);

    private final AreaCampoAjusteIrpf area;
    private final String rotulo;
    private final boolean editavel;

    CampoAjusteIrpf(AreaCampoAjusteIrpf area, String rotulo, boolean editavel) {
        this.area = area;
        this.rotulo = rotulo;
        this.editavel = editavel;
    }

    public AreaCampoAjusteIrpf getArea() {
        return area;
    }

    public String getRotulo() {
        return rotulo;
    }

    public boolean isEditavel() {
        return editavel;
    }

    public static CampoAjusteIrpf from(String valor) {
        if (valor == null || valor.isBlank()) {
            throw new IllegalArgumentException("Campo do ajuste é obrigatório");
        }
        try {
            return CampoAjusteIrpf.valueOf(valor.trim());
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("Campo de ajuste inválido: " + valor);
        }
    }
}

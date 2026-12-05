package br.com.verticelabs.pdfprocessor.domain.model;

public enum AreaCampoAjusteIrpf {
    RENDIMENTOS_TRIBUTAVEIS("Rendimentos tributáveis"),
    DEDUCOES("Deduções"),
    IMPOSTO_DEVIDO("Imposto devido"),
    IMPOSTO_PAGO("Imposto pago"),
    RESULTADO("Resultado");

    private final String rotulo;

    AreaCampoAjusteIrpf(String rotulo) {
        this.rotulo = rotulo;
    }

    public String getRotulo() {
        return rotulo;
    }
}

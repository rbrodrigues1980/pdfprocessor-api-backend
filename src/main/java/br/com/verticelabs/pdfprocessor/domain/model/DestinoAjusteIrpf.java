package br.com.verticelabs.pdfprocessor.domain.model;

/**
 * Destino do ajuste manual na planilha IRPF.
 */
public enum DestinoAjusteIrpf {
    DECLARACAO_ENTREGUE("Conforme declaração entregue"),
    SIMULACAO("Simulação com aproveitamento das contribuições extras");

    private final String rotulo;

    DestinoAjusteIrpf(String rotulo) {
        this.rotulo = rotulo;
    }

    public String getRotulo() {
        return rotulo;
    }

    public static DestinoAjusteIrpf from(String valor) {
        if (valor == null || valor.isBlank()) {
            throw new IllegalArgumentException("Destino do ajuste é obrigatório");
        }
        try {
            return DestinoAjusteIrpf.valueOf(valor.trim());
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("Destino de ajuste inválido: " + valor);
        }
    }
}

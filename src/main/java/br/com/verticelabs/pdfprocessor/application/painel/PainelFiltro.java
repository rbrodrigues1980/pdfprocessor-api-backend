package br.com.verticelabs.pdfprocessor.application.painel;

public record PainelFiltro(
        Integer ano,
        String empresaId,
        String status,
        String impacto,
        Boolean validado,
        Boolean ativo) {

    public boolean recorteAno() {
        return ano != null;
    }

    public boolean impactoInformado() {
        return impacto != null && !impacto.isBlank();
    }
}

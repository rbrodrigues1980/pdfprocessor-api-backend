package br.com.verticelabs.pdfprocessor.interfaces.persons.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AjusteIrpfResponse {
    private String personId;
    private String nome;
    private String cpf;
    private List<DeclaracaoAno> declaracoes;
    private String anoCalendario;
    private String exercicio;
    /** SIMPLIFICADO ou COMPLETO — controla exibição do Desconto Simplificado na tela. */
    private String tipoTributacao;
    private String destino;
    private List<AjusteIrpfCampoDto> campos;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class DeclaracaoAno {
        private String anoCalendario;
        private String exercicio;
    }
}

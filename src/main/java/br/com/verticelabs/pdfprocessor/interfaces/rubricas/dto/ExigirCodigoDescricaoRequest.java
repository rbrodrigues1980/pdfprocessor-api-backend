package br.com.verticelabs.pdfprocessor.interfaces.rubricas.dto;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

@Data
public class ExigirCodigoDescricaoRequest {
    @NotNull(message = "exigirCodigoEDescricao é obrigatório")
    private Boolean exigirCodigoEDescricao;
}

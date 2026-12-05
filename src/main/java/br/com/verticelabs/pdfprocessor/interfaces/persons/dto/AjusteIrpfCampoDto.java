package br.com.verticelabs.pdfprocessor.interfaces.persons.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AjusteIrpfCampoDto {
    private String campo;
    private String area;
    private String rotuloArea;
    private String rotulo;
    private boolean editavel;
    private boolean calculado;
    private BigDecimal valorOriginal;
    /** Override persistido ou do draft; null = sem ajuste. */
    private BigDecimal valorAjuste;
    private BigDecimal valorEfetivo;
}

package br.com.verticelabs.pdfprocessor.interfaces.persons.dto;

import lombok.Data;

import java.math.BigDecimal;
import java.util.Map;

@Data
public class AjusteIrpfPreviewRequest {
    private String anoCalendario;
    private String destino;
    /** Draft dos overrides (null = sem ajuste naquele campo). */
    private Map<String, BigDecimal> campos;
}

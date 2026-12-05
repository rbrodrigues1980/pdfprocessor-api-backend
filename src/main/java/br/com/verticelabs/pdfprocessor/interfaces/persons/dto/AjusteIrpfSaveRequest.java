package br.com.verticelabs.pdfprocessor.interfaces.persons.dto;

import lombok.Data;

import java.math.BigDecimal;
import java.util.Map;

@Data
public class AjusteIrpfSaveRequest {
    private String anoCalendario;
    private String destino;
    /** Campo → valor; null remove o override. */
    private Map<String, BigDecimal> campos;
    /** Se true, remove todos os overrides do destino/ano. */
    private Boolean limpar;
}

package br.com.verticelabs.pdfprocessor.domain.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AjusteManualIrpf {
    private DestinoAjusteIrpf destino;
    private CampoAjusteIrpf campo;
    private BigDecimal valor;
}

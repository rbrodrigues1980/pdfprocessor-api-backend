package br.com.verticelabs.pdfprocessor.application.persons;

import br.com.verticelabs.pdfprocessor.domain.model.CampoAjusteIrpf;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.EnumMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * O vigente do formulário acompanha o recálculo quando outro rendimento muda,
 * e preserva o override digitado no próprio campo.
 */
class AjusteIrpfValorEfetivoTest {

    @Test
    @DisplayName("PREV sem override próprio usa o teto recalculado, não a base antiga")
    void prevUsaRecalculoQuandoRendimentoMuda() {
        Map<CampoAjusteIrpf, BigDecimal> efetivo = new EnumMap<>(CampoAjusteIrpf.class);
        efetivo.put(CampoAjusteIrpf.PREV_COMPLEMENTAR, new BigDecimal("26377.03"));
        efetivo.put(CampoAjusteIrpf.TOTAL_RENDIMENTOS, new BigDecimal("219808.60"));

        BigDecimal vigente = AjusteIrpfUseCase.valorEfetivoExibido(
                CampoAjusteIrpf.PREV_COMPLEMENTAR,
                null,
                new BigDecimal("22071.25"),
                null,
                Map.of(),
                efetivo);

        assertEquals(new BigDecimal("26377.03"), vigente);
    }

    @Test
    @DisplayName("Override digitado em PREV prevalece sobre o teto recalculado")
    void overridePrevPrevalece() {
        Map<CampoAjusteIrpf, BigDecimal> efetivo = new EnumMap<>(CampoAjusteIrpf.class);
        efetivo.put(CampoAjusteIrpf.PREV_COMPLEMENTAR, new BigDecimal("26377.03"));

        BigDecimal vigente = AjusteIrpfUseCase.valorEfetivoExibido(
                CampoAjusteIrpf.PREV_COMPLEMENTAR,
                new BigDecimal("25000.00"),
                new BigDecimal("22071.25"),
                null,
                Map.of(),
                efetivo);

        assertEquals(new BigDecimal("25000.00"), vigente);
    }

    @Test
    @DisplayName("Total calculado acompanha o rendimento efetivo")
    void totalCalculadoAcompanha() {
        Map<CampoAjusteIrpf, BigDecimal> efetivo = new EnumMap<>(CampoAjusteIrpf.class);
        efetivo.put(CampoAjusteIrpf.TOTAL_RENDIMENTOS, new BigDecimal("219808.60"));

        BigDecimal vigente = AjusteIrpfUseCase.valorEfetivoExibido(
                CampoAjusteIrpf.TOTAL_RENDIMENTOS,
                null,
                new BigDecimal("183927.07"),
                new BigDecimal("183927.07"),
                Map.of(CampoAjusteIrpf.TOTAL_RENDIMENTOS, new BigDecimal("183927.07")),
                efetivo);

        assertEquals(new BigDecimal("219808.60"), vigente);
    }
}

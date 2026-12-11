package br.com.verticelabs.pdfprocessor.application.incometax;

import br.com.verticelabs.pdfprocessor.domain.model.CampoAjusteIrpf;
import br.com.verticelabs.pdfprocessor.domain.model.DestinoAjusteIrpf;
import br.com.verticelabs.pdfprocessor.domain.model.IrpfDeclaracaoData;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.EnumMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AjusteManualIrpfResolverTest {

    @Test
    @DisplayName("Migra campos legados para ajustesManuais SIMULACAO")
    void migrarLegado() {
        IrpfDeclaracaoData data = IrpfDeclaracaoData.builder()
                .ajusteSimulacaoRendimentosPjTitular(new BigDecimal("10.00"))
                .ajusteSimulacaoPrevComplementar(new BigDecimal("20.00"))
                .build();

        AjusteManualIrpfResolver.migrarLegado(data);

        assertEquals(new BigDecimal("10.00"),
                AjusteManualIrpfResolver.override(data, DestinoAjusteIrpf.SIMULACAO,
                        CampoAjusteIrpf.RENDIMENTOS_PJ_TITULAR));
        assertEquals(new BigDecimal("20.00"),
                AjusteManualIrpfResolver.override(data, DestinoAjusteIrpf.SIMULACAO,
                        CampoAjusteIrpf.PREV_COMPLEMENTAR));
        assertNull(AjusteManualIrpfResolver.override(data, DestinoAjusteIrpf.DECLARACAO_ENTREGUE,
                CampoAjusteIrpf.RENDIMENTOS_PJ_TITULAR));
    }

    @Test
    @DisplayName("Destinos isolados: entregue não altera simulação")
    void destinosIsolados() {
        IrpfDeclaracaoData data = IrpfDeclaracaoData.builder()
                .rendimentosTributaveisTitularPJ(new BigDecimal("100.00"))
                .rendimentosTributaveisTotal(new BigDecimal("100.00"))
                .build();

        Map<CampoAjusteIrpf, BigDecimal> campos = new EnumMap<>(CampoAjusteIrpf.class);
        campos.put(CampoAjusteIrpf.RENDIMENTOS_PJ_TITULAR, new BigDecimal("200.00"));
        AjusteManualIrpfResolver.salvarLote(data, DestinoAjusteIrpf.DECLARACAO_ENTREGUE, campos);

        IrpfDeclaracaoData entregue = AjusteManualIrpfResolver.aplicar(data, DestinoAjusteIrpf.DECLARACAO_ENTREGUE);
        IrpfDeclaracaoData simulacao = AjusteSimulacaoIrpf.paraSimulacao(data);

        assertEquals(new BigDecimal("200.00"), entregue.getRendimentosTributaveisTitularPJ());
        assertEquals(new BigDecimal("100.00"), simulacao.getRendimentosTributaveisTitularPJ());
    }

    @Test
    @DisplayName("Preservar copia o mapa completo")
    void preservar() {
        IrpfDeclaracaoData anterior = IrpfDeclaracaoData.builder()
                .ajusteSimulacaoRendimentosPjTitular(new BigDecimal("10.00"))
                .build();
        AjusteManualIrpfResolver.migrarLegado(anterior);

        Map<CampoAjusteIrpf, BigDecimal> campos = new EnumMap<>(CampoAjusteIrpf.class);
        campos.put(CampoAjusteIrpf.DESPESAS_MEDICAS, new BigDecimal("99.00"));
        AjusteManualIrpfResolver.salvarLote(anterior, DestinoAjusteIrpf.DECLARACAO_ENTREGUE, campos);

        IrpfDeclaracaoData novo = IrpfDeclaracaoData.builder()
                .rendimentosTributaveisTitularPJ(new BigDecimal("1.00"))
                .build();
        AjusteManualIrpfResolver.preservar(anterior, novo);

        assertEquals(new BigDecimal("10.00"), novo.getAjusteSimulacaoRendimentosPjTitular());
        assertEquals(new BigDecimal("99.00"),
                AjusteManualIrpfResolver.override(novo, DestinoAjusteIrpf.DECLARACAO_ENTREGUE,
                        CampoAjusteIrpf.DESPESAS_MEDICAS));
        assertTrue(novo.getAjustesManuais() != null && !novo.getAjustesManuais().isEmpty());
    }

    @Test
    @DisplayName("Rejeita salvar campo calculado")
    void rejeitaCampoCalculado() {
        IrpfDeclaracaoData data = IrpfDeclaracaoData.builder().build();
        Map<CampoAjusteIrpf, BigDecimal> campos = new EnumMap<>(CampoAjusteIrpf.class);
        campos.put(CampoAjusteIrpf.ALIQUOTA_EFETIVA, new BigDecimal("10.00"));
        assertThrows(IllegalArgumentException.class,
                () -> AjusteManualIrpfResolver.salvarLote(data, DestinoAjusteIrpf.SIMULACAO, campos));
    }

    @Test
    @DisplayName("Exig. suspensa soma no TOTAL só na Simulação")
    void exigSuspensaSomaSoNaSimulacao() {
        IrpfDeclaracaoData data = IrpfDeclaracaoData.builder()
                .rendimentosTributaveisTitularPJ(new BigDecimal("100000.00"))
                .rendimentosTributaveisTotal(new BigDecimal("100000.00"))
                .build();

        Map<CampoAjusteIrpf, BigDecimal> campos = new EnumMap<>(CampoAjusteIrpf.class);
        campos.put(CampoAjusteIrpf.RENDIMENTOS_EXIG_SUSPENSA_DEPOSITO, new BigDecimal("15000.00"));
        AjusteManualIrpfResolver.salvarLote(data, DestinoAjusteIrpf.SIMULACAO, campos);

        IrpfDeclaracaoData simulacao = AjusteManualIrpfResolver.aplicar(data, DestinoAjusteIrpf.SIMULACAO);
        IrpfDeclaracaoData entregue = AjusteManualIrpfResolver.aplicar(data, DestinoAjusteIrpf.DECLARACAO_ENTREGUE);

        assertEquals(new BigDecimal("115000.00"), simulacao.getRendimentosTributaveisTotal());
        assertEquals(new BigDecimal("100000.00"), entregue.getRendimentosTributaveisTotal());
        assertEquals(BigDecimal.ZERO,
                AjusteManualIrpfResolver.lerOriginal(data, CampoAjusteIrpf.RENDIMENTOS_EXIG_SUSPENSA_DEPOSITO));
    }
}

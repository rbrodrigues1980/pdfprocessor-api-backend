package br.com.verticelabs.pdfprocessor.application.incometax;

import br.com.verticelabs.pdfprocessor.domain.model.CampoAjusteIrpf;
import br.com.verticelabs.pdfprocessor.domain.model.DestinoAjusteIrpf;
import br.com.verticelabs.pdfprocessor.domain.model.IrpfDeclaracaoData;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Ajustes manuais da simulação com aproveitamento das contribuições extras.
 * Mantém compatibilidade com campos legados e delega ao {@link AjusteManualIrpfResolver}.
 */
public final class AjusteSimulacaoIrpf {

    public static final String ROTULO_IMPOSTO_DEPOSITO =
            "Imposto Recolhido Através de Depósito Judicial Processo Cível";

    private static final RoundingMode RM = RoundingMode.HALF_UP;

    private AjusteSimulacaoIrpf() {
    }

    /**
     * Cópia para o motor e para o bloco 2, com overrides de {@link DestinoAjusteIrpf#SIMULACAO}.
     * Sem overrides, devolve a própria declaração.
     */
    public static IrpfDeclaracaoData paraSimulacao(IrpfDeclaracaoData data) {
        if (data == null) {
            return null;
        }
        AjusteManualIrpfResolver.migrarLegado(data);
        if (AjusteManualIrpfResolver.mapa(data, DestinoAjusteIrpf.SIMULACAO).isEmpty()
                && data.getAjusteSimulacaoRendimentosPjTitular() == null
                && data.getAjusteSimulacaoPrevOficialPublica() == null
                && data.getAjusteSimulacaoPrevOficialRra() == null
                && data.getAjusteSimulacaoPrevComplementar() == null
                && data.getAjusteSimulacaoImpostoDepositoJudicialCivel() == null) {
            return data;
        }
        // Compat: só legado de PJ → mesma fórmula histórica (total − PJ + manual)
        if (data.getAjusteSimulacaoRendimentosPjTitular() != null
                && AjusteManualIrpfResolver.mapa(data, DestinoAjusteIrpf.SIMULACAO).size() == 1
                && AjusteManualIrpfResolver.override(data, DestinoAjusteIrpf.SIMULACAO,
                        CampoAjusteIrpf.RENDIMENTOS_PJ_TITULAR) != null
                && data.getAjusteSimulacaoPrevOficialPublica() == null
                && data.getAjusteSimulacaoPrevOficialRra() == null
                && data.getAjusteSimulacaoPrevComplementar() == null
                && data.getAjusteSimulacaoImpostoDepositoJudicialCivel() == null) {
            BigDecimal manual = data.getAjusteSimulacaoRendimentosPjTitular();
            BigDecimal pjDeclarado = nvl(data.getRendimentosTributaveisTitularPJ());
            BigDecimal total = nvl(data.getRendimentosTributaveisTotal()).subtract(pjDeclarado).add(manual);
            return data.toBuilder()
                    .rendimentosTributaveisTitularPJ(manual)
                    .rendimentosTributaveisTotal(total.setScale(2, RM))
                    .build();
        }
        return AjusteManualIrpfResolver.aplicar(data, DestinoAjusteIrpf.SIMULACAO);
    }

    /** Visão da declaração entregue com overrides de {@link DestinoAjusteIrpf#DECLARACAO_ENTREGUE}. */
    public static IrpfDeclaracaoData paraDeclaracaoEntregue(IrpfDeclaracaoData data) {
        if (data == null) {
            return null;
        }
        AjusteManualIrpfResolver.migrarLegado(data);
        return AjusteManualIrpfResolver.aplicar(data, DestinoAjusteIrpf.DECLARACAO_ENTREGUE);
    }

    /** {@code null} quando o lançamento não foi informado. */
    public static BigDecimal impostoDepositoJudicialCivel(IrpfDeclaracaoData data) {
        if (data == null) {
            return null;
        }
        AjusteManualIrpfResolver.migrarLegado(data);
        return AjusteManualIrpfResolver.override(
                data, DestinoAjusteIrpf.SIMULACAO, CampoAjusteIrpf.IMPOSTO_DEPOSITO_JUDICIAL_CIVEL);
    }

    public static BigDecimal somarImpostoDepositoJudicialCivel(BigDecimal totalPago, IrpfDeclaracaoData data) {
        BigDecimal extra = impostoDepositoJudicialCivel(data);
        if (extra == null) {
            return nvl(totalPago);
        }
        return nvl(totalPago).add(extra);
    }

    /** Mantém os lançamentos manuais quando a extração substitui o {@code irpfData}. */
    public static void preservar(IrpfDeclaracaoData anterior, IrpfDeclaracaoData novo) {
        AjusteManualIrpfResolver.preservar(anterior, novo);
    }

    private static BigDecimal nvl(BigDecimal valor) {
        return valor != null ? valor : BigDecimal.ZERO;
    }
}

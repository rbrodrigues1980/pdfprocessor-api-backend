package br.com.verticelabs.pdfprocessor.application.incometax;

import br.com.verticelabs.pdfprocessor.domain.model.AjusteManualIrpf;
import br.com.verticelabs.pdfprocessor.domain.model.CampoAjusteIrpf;
import br.com.verticelabs.pdfprocessor.domain.model.DestinoAjusteIrpf;
import br.com.verticelabs.pdfprocessor.domain.model.IrpfDeclaracaoData;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * Resolve overrides manuais por destino, migra campos legados e aplica valores efetivos.
 */
public final class AjusteManualIrpfResolver {

    private static final RoundingMode RM = RoundingMode.HALF_UP;

    /** Deduções legais editáveis (exclui Desconto Simplificado). */
    private static final CampoAjusteIrpf[] DEDUCOES_LEGAIS = {
            CampoAjusteIrpf.PREV_OFICIAL_PUBLICA,
            CampoAjusteIrpf.PREV_OFICIAL_RRA,
            CampoAjusteIrpf.PREV_COMPLEMENTAR,
            CampoAjusteIrpf.DEDUCAO_DEPENDENTES,
            CampoAjusteIrpf.DESPESAS_INSTRUCAO,
            CampoAjusteIrpf.DESPESAS_MEDICAS,
            CampoAjusteIrpf.PENSAO_JUDICIAL,
            CampoAjusteIrpf.PENSAO_ESCRITURA,
            CampoAjusteIrpf.PENSAO_JUDICIAL_RRA,
            CampoAjusteIrpf.LIVRO_CAIXA
    };

    private AjusteManualIrpfResolver() {
    }

    /** True se houver override em qualquer dedução legal (não DS). */
    public static boolean temOverrideDeducaoLegal(IrpfDeclaracaoData data, DestinoAjusteIrpf destino) {
        return temOverrideDeducaoLegal(mapa(data, destino));
    }

    public static boolean temOverrideDeducaoLegal(Map<CampoAjusteIrpf, BigDecimal> overrides) {
        if (overrides == null || overrides.isEmpty()) {
            return false;
        }
        for (CampoAjusteIrpf campo : DEDUCOES_LEGAIS) {
            if (overrides.get(campo) != null) {
                return true;
            }
        }
        return false;
    }

    /** Migra os 5 campos legados {@code ajusteSimulacao*} para {@code ajustesManuais} (SIMULACAO). */
    public static void migrarLegado(IrpfDeclaracaoData data) {
        if (data == null) {
            return;
        }
        Map<CampoAjusteIrpf, BigDecimal> existentes = mapa(data, DestinoAjusteIrpf.SIMULACAO);
        putSeAusente(data, DestinoAjusteIrpf.SIMULACAO, CampoAjusteIrpf.RENDIMENTOS_PJ_TITULAR,
                data.getAjusteSimulacaoRendimentosPjTitular(), existentes);
        putSeAusente(data, DestinoAjusteIrpf.SIMULACAO, CampoAjusteIrpf.PREV_OFICIAL_PUBLICA,
                data.getAjusteSimulacaoPrevOficialPublica(), existentes);
        putSeAusente(data, DestinoAjusteIrpf.SIMULACAO, CampoAjusteIrpf.PREV_OFICIAL_RRA,
                data.getAjusteSimulacaoPrevOficialRra(), existentes);
        putSeAusente(data, DestinoAjusteIrpf.SIMULACAO, CampoAjusteIrpf.PREV_COMPLEMENTAR,
                data.getAjusteSimulacaoPrevComplementar(), existentes);
        putSeAusente(data, DestinoAjusteIrpf.SIMULACAO, CampoAjusteIrpf.IMPOSTO_DEPOSITO_JUDICIAL_CIVEL,
                data.getAjusteSimulacaoImpostoDepositoJudicialCivel(), existentes);
        sincronizarLegado(data);
    }

    public static Map<CampoAjusteIrpf, BigDecimal> mapa(IrpfDeclaracaoData data, DestinoAjusteIrpf destino) {
        Map<CampoAjusteIrpf, BigDecimal> map = new EnumMap<>(CampoAjusteIrpf.class);
        if (data == null || data.getAjustesManuais() == null) {
            return map;
        }
        for (AjusteManualIrpf ajuste : data.getAjustesManuais()) {
            if (ajuste == null || ajuste.getDestino() != destino || ajuste.getCampo() == null
                    || ajuste.getValor() == null) {
                continue;
            }
            map.put(ajuste.getCampo(), ajuste.getValor());
        }
        return map;
    }

    public static BigDecimal override(IrpfDeclaracaoData data, DestinoAjusteIrpf destino, CampoAjusteIrpf campo) {
        return mapa(data, destino).get(campo);
    }

    public static BigDecimal efetivo(
            IrpfDeclaracaoData data, DestinoAjusteIrpf destino, CampoAjusteIrpf campo, BigDecimal original) {
        BigDecimal ajuste = override(data, destino, campo);
        return ajuste != null ? ajuste : original;
    }

    /**
     * Cópia com campos editáveis substituídos pelos overrides do destino.
     * Também espelha nos campos legados quando destino = SIMULACAO (compat Excel).
     */
    public static IrpfDeclaracaoData aplicar(IrpfDeclaracaoData original, DestinoAjusteIrpf destino) {
        if (original == null) {
            return null;
        }
        migrarLegado(original);
        Map<CampoAjusteIrpf, BigDecimal> ov = mapa(original, destino);
        IrpfDeclaracaoData.IrpfDeclaracaoDataBuilder b = original.toBuilder();

        BigDecimal pjTitular = efetivo(ov, CampoAjusteIrpf.RENDIMENTOS_PJ_TITULAR,
                original.getRendimentosTributaveisTitularPJ());
        BigDecimal pjDep = efetivo(ov, CampoAjusteIrpf.RENDIMENTOS_PJ_DEPENDENTES,
                original.getRendimentosTributaveisDependentesPJ());
        BigDecimal pfTitular = efetivo(ov, CampoAjusteIrpf.RENDIMENTOS_PF_TITULAR,
                original.getRendimentosTributaveisTitularPF());
        BigDecimal pfDep = efetivo(ov, CampoAjusteIrpf.RENDIMENTOS_PF_DEPENDENTES,
                original.getRendimentosTributaveisDependentesPF());
        BigDecimal acumTitular = efetivo(ov, CampoAjusteIrpf.RENDIMENTOS_ACUMULADOS_TITULAR,
                original.getRendimentosAcumuladosTitular());
        BigDecimal acumDep = efetivo(ov, CampoAjusteIrpf.RENDIMENTOS_ACUMULADOS_DEPENDENTES,
                original.getRendimentosAcumuladosDependentes());
        BigDecimal rural = efetivo(ov, CampoAjusteIrpf.RESULTADO_ATIVIDADE_RURAL,
                original.getResultadoAtividadeRural());
        // Exigibilidade suspensa / depósito judicial: só entra no total da Simulação.
        BigDecimal exigSuspensaDeposito = destino == DestinoAjusteIrpf.SIMULACAO
                ? efetivo(ov, CampoAjusteIrpf.RENDIMENTOS_EXIG_SUSPENSA_DEPOSITO, BigDecimal.ZERO)
                : BigDecimal.ZERO;

        BigDecimal totalRend = nvl(pjTitular).add(nvl(pjDep)).add(nvl(pfTitular)).add(nvl(pfDep))
                .add(nvl(acumTitular)).add(nvl(acumDep)).add(nvl(rural))
                .add(nvl(exigSuspensaDeposito))
                .setScale(2, RM);

        b.rendimentosTributaveisTitularPJ(pjTitular)
                .rendimentosTributaveisDependentesPJ(pjDep)
                .rendimentosTributaveisTitularPF(pfTitular)
                .rendimentosTributaveisDependentesPF(pfDep)
                .rendimentosAcumuladosTitular(acumTitular)
                .rendimentosAcumuladosDependentes(acumDep)
                .resultadoAtividadeRural(rural)
                .rendimentosTributaveisTotal(totalRend);

        b.contribuicaoPrevidenciaOficialResumo(efetivo(ov, CampoAjusteIrpf.PREV_OFICIAL_PUBLICA,
                        original.getContribuicaoPrevidenciaOficialResumo()))
                .contribuicaoPrevidenciaOficialRra(efetivo(ov, CampoAjusteIrpf.PREV_OFICIAL_RRA,
                        original.getContribuicaoPrevidenciaOficialRra()))
                .contribuicaoPrevidenciaPrivada(efetivo(ov, CampoAjusteIrpf.PREV_COMPLEMENTAR,
                        original.getContribuicaoPrevidenciaPrivada()))
                .deducaoDependentes(efetivo(ov, CampoAjusteIrpf.DEDUCAO_DEPENDENTES,
                        original.getDeducaoDependentes()))
                .despesasInstrucao(efetivo(ov, CampoAjusteIrpf.DESPESAS_INSTRUCAO,
                        original.getDespesasInstrucao()))
                .despesasMedicas(efetivo(ov, CampoAjusteIrpf.DESPESAS_MEDICAS,
                        original.getDespesasMedicas()))
                .pensaoAlimenticiaJudicial(efetivo(ov, CampoAjusteIrpf.PENSAO_JUDICIAL,
                        original.getPensaoAlimenticiaJudicial()))
                .pensaoAlimenticiaEscrituraPublica(efetivo(ov, CampoAjusteIrpf.PENSAO_ESCRITURA,
                        original.getPensaoAlimenticiaEscrituraPublica()))
                .pensaoAlimenticiaJudicialRra(efetivo(ov, CampoAjusteIrpf.PENSAO_JUDICIAL_RRA,
                        original.getPensaoAlimenticiaJudicialRra()))
                .livroCaixa(efetivo(ov, CampoAjusteIrpf.LIVRO_CAIXA, original.getLivroCaixa()))
                .descontoSimplificado(efetivo(ov, CampoAjusteIrpf.DESCONTO_SIMPLIFICADO,
                        original.getDescontoSimplificado()))
                .deducaoIncentivo(efetivo(ov, CampoAjusteIrpf.DEDUCAO_INCENTIVO,
                        original.getDeducaoIncentivo()))
                .contribuicaoPatronalPrevidenciaSocial(efetivo(ov, CampoAjusteIrpf.PREV_EMPREGADOR_DOMESTICO,
                        original.getContribuicaoPatronalPrevidenciaSocial()))
                .impostoSobreRRA(efetivo(ov, CampoAjusteIrpf.IMPOSTO_DEVIDO_RRA,
                        original.getImpostoSobreRRA()))
                .impostoSobreLei14754(efetivo(ov, CampoAjusteIrpf.IMPOSTO_LEI_14754,
                        original.getImpostoSobreLei14754()))
                .impostoRetidoFonteTitular(efetivo(ov, CampoAjusteIrpf.IRRF_TITULAR,
                        original.getImpostoRetidoFonteTitular()))
                .impostoRetidoDependentes(efetivo(ov, CampoAjusteIrpf.IRRF_DEPENDENTES,
                        original.getImpostoRetidoDependentes()))
                .carneLeaoTitular(efetivo(ov, CampoAjusteIrpf.CARNE_LEAO_TITULAR,
                        original.getCarneLeaoTitular()))
                .carneLeaoDependentes(efetivo(ov, CampoAjusteIrpf.CARNE_LEAO_DEPENDENTES,
                        original.getCarneLeaoDependentes()))
                .impostoComplementar(efetivo(ov, CampoAjusteIrpf.IMPOSTO_COMPLEMENTAR,
                        original.getImpostoComplementar()))
                .impostoPagoExterior(efetivo(ov, CampoAjusteIrpf.IMPOSTO_PAGO_EXTERIOR,
                        original.getImpostoPagoExterior()))
                .impostoRetidoFonteLei11033(efetivo(ov, CampoAjusteIrpf.IRRF_LEI_11033,
                        original.getImpostoRetidoFonteLei11033()))
                .impostoRetidoRRA(efetivo(ov, CampoAjusteIrpf.IRRF_RRA, original.getImpostoRetidoRRA()));

        if (destino == DestinoAjusteIrpf.SIMULACAO) {
            b.ajusteSimulacaoRendimentosPjTitular(ov.get(CampoAjusteIrpf.RENDIMENTOS_PJ_TITULAR))
                    .ajusteSimulacaoPrevOficialPublica(ov.get(CampoAjusteIrpf.PREV_OFICIAL_PUBLICA))
                    .ajusteSimulacaoPrevOficialRra(ov.get(CampoAjusteIrpf.PREV_OFICIAL_RRA))
                    .ajusteSimulacaoPrevComplementar(ov.get(CampoAjusteIrpf.PREV_COMPLEMENTAR))
                    .ajusteSimulacaoImpostoDepositoJudicialCivel(
                            ov.get(CampoAjusteIrpf.IMPOSTO_DEPOSITO_JUDICIAL_CIVEL));
        }

        return b.build();
    }

    /** Substitui o lote de overrides do destino; {@code null} no mapa remove o campo. */
    public static void salvarLote(
            IrpfDeclaracaoData data, DestinoAjusteIrpf destino, Map<CampoAjusteIrpf, BigDecimal> campos) {
        if (data == null || destino == null) {
            return;
        }
        migrarLegado(data);
        if (data.getAjustesManuais() == null) {
            data.setAjustesManuais(new ArrayList<>());
        }
        if (campos == null || campos.isEmpty()) {
            sincronizarLegado(data);
            return;
        }
        for (Map.Entry<CampoAjusteIrpf, BigDecimal> entry : campos.entrySet()) {
            CampoAjusteIrpf campo = entry.getKey();
            if (campo == null || !campo.isEditavel()) {
                throw new IllegalArgumentException(
                        "Campo não editável: " + (campo != null ? campo.name() : "null"));
            }
            remover(data, destino, campo);
            if (entry.getValue() != null) {
                data.getAjustesManuais().add(AjusteManualIrpf.builder()
                        .destino(destino)
                        .campo(campo)
                        .valor(entry.getValue().setScale(2, RM))
                        .build());
            }
        }
        sincronizarLegado(data);
    }

    public static void limparDestino(IrpfDeclaracaoData data, DestinoAjusteIrpf destino) {
        if (data == null || data.getAjustesManuais() == null || destino == null) {
            return;
        }
        data.getAjustesManuais().removeIf(a -> a != null && a.getDestino() == destino);
        sincronizarLegado(data);
    }

    public static void preservar(IrpfDeclaracaoData anterior, IrpfDeclaracaoData novo) {
        if (anterior == null || novo == null) {
            return;
        }
        migrarLegado(anterior);
        if (anterior.getAjustesManuais() != null) {
            novo.setAjustesManuais(new ArrayList<>(anterior.getAjustesManuais()));
        }
        sincronizarLegado(novo);
    }

    public static BigDecimal lerOriginal(IrpfDeclaracaoData data, CampoAjusteIrpf campo) {
        if (data == null || campo == null) {
            return null;
        }
        return switch (campo) {
            case RENDIMENTOS_PJ_TITULAR -> data.getRendimentosTributaveisTitularPJ();
            case RENDIMENTOS_PJ_DEPENDENTES -> data.getRendimentosTributaveisDependentesPJ();
            case RENDIMENTOS_PF_TITULAR -> data.getRendimentosTributaveisTitularPF();
            case RENDIMENTOS_PF_DEPENDENTES -> data.getRendimentosTributaveisDependentesPF();
            case RENDIMENTOS_ACUMULADOS_TITULAR -> data.getRendimentosAcumuladosTitular();
            case RENDIMENTOS_ACUMULADOS_DEPENDENTES -> data.getRendimentosAcumuladosDependentes();
            case RESULTADO_ATIVIDADE_RURAL -> data.getResultadoAtividadeRural();
            case RENDIMENTOS_EXIG_SUSPENSA_DEPOSITO -> BigDecimal.ZERO;
            case TOTAL_RENDIMENTOS -> data.getRendimentosTributaveisTotal();
            case PREV_OFICIAL_PUBLICA -> data.getContribuicaoPrevidenciaOficialResumo();
            case PREV_OFICIAL_RRA -> data.getContribuicaoPrevidenciaOficialRra();
            case PREV_COMPLEMENTAR -> data.getContribuicaoPrevidenciaPrivada();
            case DEDUCAO_DEPENDENTES -> data.getDeducaoDependentes();
            case DESPESAS_INSTRUCAO -> data.getDespesasInstrucao();
            case DESPESAS_MEDICAS -> data.getDespesasMedicas();
            case PENSAO_JUDICIAL -> data.getPensaoAlimenticiaJudicial();
            case PENSAO_ESCRITURA -> data.getPensaoAlimenticiaEscrituraPublica();
            case PENSAO_JUDICIAL_RRA -> data.getPensaoAlimenticiaJudicialRra();
            case LIVRO_CAIXA -> data.getLivroCaixa();
            case DESCONTO_SIMPLIFICADO -> data.getDescontoSimplificado();
            case TOTAL_DEDUCOES -> data.getDeducoesTotal();
            case BASE_CALCULO -> data.getBaseCalculoImposto();
            case IMPOSTO_DEVIDO -> data.getImpostoDevido();
            case DEDUCAO_INCENTIVO -> data.getDeducaoIncentivo();
            case IMPOSTO_DEVIDO_I -> data.getImpostoDevidoI();
            case PREV_EMPREGADOR_DOMESTICO -> data.getContribuicaoPatronalPrevidenciaSocial();
            case IMPOSTO_DEVIDO_II -> data.getImpostoDevidoII();
            case IMPOSTO_DEVIDO_RRA -> data.getImpostoSobreRRA();
            case IMPOSTO_LEI_14754 -> data.getImpostoSobreLei14754();
            case ALIQUOTA_EFETIVA -> data.getAliquotaEfetiva();
            case TOTAL_IMPOSTO_DEVIDO -> data.getTotalImpostoDevido();
            case IRRF_TITULAR -> data.getImpostoRetidoFonteTitular();
            case IRRF_DEPENDENTES -> data.getImpostoRetidoDependentes();
            case CARNE_LEAO_TITULAR -> data.getCarneLeaoTitular();
            case CARNE_LEAO_DEPENDENTES -> data.getCarneLeaoDependentes();
            case IMPOSTO_COMPLEMENTAR -> data.getImpostoComplementar();
            case IMPOSTO_PAGO_EXTERIOR -> data.getImpostoPagoExterior();
            case IRRF_LEI_11033 -> data.getImpostoRetidoFonteLei11033();
            case IRRF_RRA -> data.getImpostoRetidoRRA();
            case IMPOSTO_DEPOSITO_JUDICIAL_CIVEL -> null;
            case TOTAL_IMPOSTO_PAGO -> data.getImpostoPagoTotal();
            case IMPOSTO_A_RESTITUIR -> data.getImpostoRestituir();
            case SALDO_IMPOSTO_A_PAGAR -> data.getSaldoImpostoPagar();
        };
    }

    private static void sincronizarLegado(IrpfDeclaracaoData data) {
        Map<CampoAjusteIrpf, BigDecimal> sim = mapa(data, DestinoAjusteIrpf.SIMULACAO);
        data.setAjusteSimulacaoRendimentosPjTitular(sim.get(CampoAjusteIrpf.RENDIMENTOS_PJ_TITULAR));
        data.setAjusteSimulacaoPrevOficialPublica(sim.get(CampoAjusteIrpf.PREV_OFICIAL_PUBLICA));
        data.setAjusteSimulacaoPrevOficialRra(sim.get(CampoAjusteIrpf.PREV_OFICIAL_RRA));
        data.setAjusteSimulacaoPrevComplementar(sim.get(CampoAjusteIrpf.PREV_COMPLEMENTAR));
        data.setAjusteSimulacaoImpostoDepositoJudicialCivel(
                sim.get(CampoAjusteIrpf.IMPOSTO_DEPOSITO_JUDICIAL_CIVEL));
    }

    private static void putSeAusente(
            IrpfDeclaracaoData data,
            DestinoAjusteIrpf destino,
            CampoAjusteIrpf campo,
            BigDecimal valor,
            Map<CampoAjusteIrpf, BigDecimal> existentes) {
        if (valor == null || existentes.containsKey(campo)) {
            return;
        }
        if (data.getAjustesManuais() == null) {
            data.setAjustesManuais(new ArrayList<>());
        }
        data.getAjustesManuais().add(AjusteManualIrpf.builder()
                .destino(destino)
                .campo(campo)
                .valor(valor)
                .build());
        existentes.put(campo, valor);
    }

    private static void remover(IrpfDeclaracaoData data, DestinoAjusteIrpf destino, CampoAjusteIrpf campo) {
        if (data.getAjustesManuais() == null) {
            return;
        }
        Iterator<AjusteManualIrpf> it = data.getAjustesManuais().iterator();
        while (it.hasNext()) {
            AjusteManualIrpf a = it.next();
            if (a != null && a.getDestino() == destino && a.getCampo() == campo) {
                it.remove();
            }
        }
    }

    private static BigDecimal efetivo(Map<CampoAjusteIrpf, BigDecimal> ov, CampoAjusteIrpf campo, BigDecimal original) {
        BigDecimal ajuste = ov.get(campo);
        return ajuste != null ? ajuste : original;
    }

    private static BigDecimal nvl(BigDecimal v) {
        return v != null ? v : BigDecimal.ZERO;
    }
}

package br.com.verticelabs.pdfprocessor.infrastructure.excel;

import br.com.verticelabs.pdfprocessor.application.incometax.IrpfResultadoPorDestinoCalculator;
import br.com.verticelabs.pdfprocessor.application.incometax.IrpfResultadoPorDestinoCalculator.CalculoDestino;
import br.com.verticelabs.pdfprocessor.domain.model.DestinoAjusteIrpf;
import br.com.verticelabs.pdfprocessor.domain.model.IrParametrosAnuais;
import br.com.verticelabs.pdfprocessor.domain.model.IrTabelaTributacao;
import br.com.verticelabs.pdfprocessor.domain.model.InformeRendimentosData;
import br.com.verticelabs.pdfprocessor.domain.model.InformeRendimentosData.InformacaoComplementarJudiciaria;
import br.com.verticelabs.pdfprocessor.domain.model.IrpfDeclaracaoData;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Regras de negócio da aba Resumo Geral (colunas B–H por ano-calendário).
 */
@Component
@Slf4j
public class ExcelResumoGeralHelper {

    private static final RoundingMode RM = RoundingMode.HALF_UP;
    private static final BigDecimal ZERO = BigDecimal.ZERO;
    private static final Comparator<String> COMPARADOR_ANO_CALENDARIO = Comparator.comparingInt(
            ExcelResumoGeralHelper::parseAnoCalendario);

    public static final BigDecimal PERCENTUAL_HONORARIOS_DEFAULT = new BigDecimal("0.12");
    /** @deprecated use {@link #PERCENTUAL_HONORARIOS_DEFAULT} */
    @Deprecated
    public static final BigDecimal PERCENTUAL_HONORARIOS = PERCENTUAL_HONORARIOS_DEFAULT;
    public static final String OBS_SEM_IMPACTO = "Sem impacto financeiro - Sistema de tributação";
    public static final String OBS_IMPACTO = "Impacto financeiro";
    public static final String ORIGEM_IMPOSTO_A_RESTITUIR = "IMPOSTO A RESTITUIR";
    public static final String ORIGEM_SALDO_IMPOSTO_A_PAGAR = "SALDO DE IMPOSTO A PAGAR";
    public static final String RODAPE_LABEL = "Responsável:";
    public static final String RODAPE_NOME = "Vanderson Luiz Burracini";
    public static final String RODAPE_ECONOMISTA = "Economista - CORECON SP 2ª Região Reg. 36.432";

    public static final Map<String, LocalDate> DATAS_VENCIMENTO;

    static {
        Map<String, LocalDate> map = new LinkedHashMap<>();
        map.put("2016", LocalDate.of(2017, 4, 30));
        map.put("2017", LocalDate.of(2018, 4, 30));
        map.put("2018", LocalDate.of(2019, 4, 30));
        map.put("2019", LocalDate.of(2020, 6, 30));
        map.put("2020", LocalDate.of(2021, 5, 31));
        map.put("2021", LocalDate.of(2022, 5, 31));
        map.put("2022", LocalDate.of(2023, 5, 31));
        map.put("2023", LocalDate.of(2024, 5, 31));
        map.put("2024", LocalDate.of(2025, 5, 30));
        map.put("2025", LocalDate.of(2026, 5, 29));
        DATAS_VENCIMENTO = Collections.unmodifiableMap(map);
    }

    private final IrpfResultadoPorDestinoCalculator resultadoPorDestinoCalculator;

    /**
     * Resultado do bloco 2 (simulação planilha): restituição, saldo e valor positivo para Resumo Geral.
     */
    public record ResultadoBloco2Simulacao(
            BigDecimal restituir,
            BigDecimal saldoPagar,
            BigDecimal valorPositivo) {
    }

    public ExcelResumoGeralHelper(IrpfResultadoPorDestinoCalculator resultadoPorDestinoCalculator) {
        this.resultadoPorDestinoCalculator = resultadoPorDestinoCalculator;
    }

    public List<ExcelResumoGeralLinhaDTO> montarLinhas(
            Map<String, IrpfDeclaracaoData> irpfDeclaracoes,
            Map<String, BigDecimal> prevComplPorAno,
            Map<String, List<IrTabelaTributacao>> tabelasTributacao,
            Map<String, IrParametrosAnuais> parametrosTributacao) {
        return montarLinhas(irpfDeclaracoes, prevComplPorAno, tabelasTributacao, parametrosTributacao, Map.of());
    }

    public List<ExcelResumoGeralLinhaDTO> montarLinhas(
            Map<String, IrpfDeclaracaoData> irpfDeclaracoes,
            Map<String, BigDecimal> prevComplPorAno,
            Map<String, List<IrTabelaTributacao>> tabelasTributacao,
            Map<String, IrParametrosAnuais> parametrosTributacao,
            Map<String, InformeRendimentosData> informesPorAno) {

        if (irpfDeclaracoes == null || irpfDeclaracoes.isEmpty()) {
            return List.of();
        }

        Map<String, IrpfDeclaracaoData> declaracoesAlinhadas = prevComplPorAno != null && !prevComplPorAno.isEmpty()
                ? filtrarDeclaracoesPorAnosContracheque(irpfDeclaracoes, prevComplPorAno.keySet())
                : irpfDeclaracoes;

        if (declaracoesAlinhadas.isEmpty()) {
            return List.of();
        }

        List<ExcelResumoGeralLinhaDTO> linhas = new ArrayList<>();
        TreeMap<String, IrpfDeclaracaoData> ordenados = new TreeMap<>(COMPARADOR_ANO_CALENDARIO);
        ordenados.putAll(declaracoesAlinhadas);

        for (Map.Entry<String, IrpfDeclaracaoData> entry : ordenados.entrySet()) {
            String ano = entry.getKey();
            IrpfDeclaracaoData data = entry.getValue();
            if (data == null) {
                continue;
            }
            BigDecimal prevCompl = prevComplPorAno != null
                    ? prevComplPorAno.getOrDefault(ano, ZERO)
                    : ZERO;
            List<IrTabelaTributacao> faixas = tabelasTributacao != null
                    ? tabelasTributacao.getOrDefault(ano, List.of())
                    : List.of();
            IrParametrosAnuais params = parametrosTributacao != null ? parametrosTributacao.get(ano) : null;
            InformeRendimentosData informe = informesPorAno != null ? informesPorAno.get(ano) : null;
            linhas.add(montarLinha(ano, data, prevCompl, faixas, params, informe));
        }
        return linhas;
    }

    /**
     * Mantém apenas declarações cujo ano-calendário possui contracheque processado.
     * Ex.: contracheque 2016 → usa declaração exercício 2017 / ano-calendário 2016;
     * declaração exercício 2016 / ano-calendário 2015 é ignorada.
     */
    public Map<String, IrpfDeclaracaoData> filtrarDeclaracoesPorAnosContracheque(
            Map<String, IrpfDeclaracaoData> declaracoes,
            java.util.Collection<String> anosContracheque) {

        if (declaracoes == null || declaracoes.isEmpty()) {
            return Map.of();
        }
        if (anosContracheque == null || anosContracheque.isEmpty()) {
            return Map.of();
        }

        java.util.Set<String> anos = anosContracheque.stream()
                .filter(a -> a != null && !a.isBlank())
                .map(String::trim)
                .collect(java.util.stream.Collectors.toSet());

        Map<String, IrpfDeclaracaoData> filtradas = new LinkedHashMap<>();
        for (Map.Entry<String, IrpfDeclaracaoData> entry : declaracoes.entrySet()) {
            String ano = entry.getKey() != null ? entry.getKey().trim() : null;
            if (ano != null && anos.contains(ano)) {
                filtradas.put(ano, entry.getValue());
            } else if (ano != null) {
                IrpfDeclaracaoData data = entry.getValue();
                log.info(
                        "Declaração IR ignorada: ano-calendário {} (exercício {}) — sem contracheque do ano",
                        ano,
                        data != null ? data.getExercicio() : "?");
            }
        }
        return filtradas;
    }

    public List<ExcelResumoGeralLinhaDTO> ordenarPorAnoCalendario(List<ExcelResumoGeralLinhaDTO> linhas) {
        if (linhas == null || linhas.isEmpty()) {
            return List.of();
        }
        return linhas.stream()
                .sorted(Comparator.comparingInt(l -> parseAnoCalendario(l.getAnoCalendario())))
                .toList();
    }

    private static int parseAnoCalendario(String ano) {
        if (ano == null || ano.isBlank()) {
            return Integer.MAX_VALUE;
        }
        try {
            return Integer.parseInt(ano.trim());
        } catch (NumberFormatException e) {
            return Integer.MAX_VALUE;
        }
    }

    public ExcelResumoGeralLinhaDTO montarLinha(
            String ano,
            IrpfDeclaracaoData data,
            BigDecimal prevComplPlanilha,
            List<IrTabelaTributacao> faixasTabela,
            IrParametrosAnuais paramsAno) {
        return montarLinha(ano, data, prevComplPlanilha, faixasTabela, paramsAno, null);
    }

    public ExcelResumoGeralLinhaDTO montarLinha(
            String ano,
            IrpfDeclaracaoData data,
            BigDecimal prevComplPlanilha,
            List<IrTabelaTributacao> faixasTabela,
            IrParametrosAnuais paramsAno,
            InformeRendimentosData informeRendimentos) {

        BlocoSeguro entregue = calcularResultadoDeclaracaoEntregueSeguro(
                ano, data, faixasTabela, paramsAno, informeRendimentos);
        BlocoSeguro simulado = calcularResultadoBloco2SimulacaoSeguro(
                ano, data, prevComplPlanilha, faixasTabela, paramsAno, informeRendimentos);
        ResultadoBloco2Simulacao blocoEntregue = entregue.resultado();
        ResultadoBloco2Simulacao bloco2 = simulado.resultado();
        boolean fallbackPdf = entregue.fallbackPdf() || simulado.fallbackPdf();

        BigDecimal valorDeclaracao = extrairResultadoPositivo(blocoEntregue.restituir(), blocoEntregue.saldoPagar());
        BigDecimal valorSimulacao = calcularValorColunaC(data, bloco2);
        String origemValorDeclaracao = extrairTipoResultadoPositivo(
                blocoEntregue.restituir(), blocoEntregue.saldoPagar());
        String origemValorSimulacao = extrairTipoResultadoPositivo(bloco2.restituir(), bloco2.saldoPagar());
        BigDecimal principal = calcularPrincipal(blocoEntregue, bloco2);

        // Sem impacto financeiro (principal = 0): a mudança de sistema de tributação não
        // beneficia o contribuinte (simulação igual ou pior), então a coluna
        // de valores com deduções (Tema 1.224/STJ) repete o valor da declaração (regime entregue),
        // e não o valor simulado. Regra simétrica para imposto a pagar e a restituir.
        boolean semImpacto = principal.compareTo(ZERO) == 0;
        if (semImpacto && valorDeclaracao.compareTo(ZERO) > 0) {
            valorSimulacao = valorDeclaracao;
            origemValorSimulacao = origemValorDeclaracao;
        }
        String observacao = semImpacto ? OBS_SEM_IMPACTO : OBS_IMPACTO;

        return ExcelResumoGeralLinhaDTO.builder()
                .anoCalendario(ano)
                .valorDeclaracao(valorDeclaracao)
                .origemValorDeclaracao(origemValorDeclaracao)
                .valorSimulacao(valorSimulacao)
                .origemValorSimulacao(origemValorSimulacao)
                .principal(principal)
                .selicAcumulada(ZERO)
                .valorCorrecao(ZERO)
                .principalMaisCorrecao(ZERO)
                .observacao(observacao)
                .dataVencimento(DATAS_VENCIMENTO.get(ano))
                .fallbackPdf(fallbackPdf)
                .build();
    }

    private record BlocoSeguro(ResultadoBloco2Simulacao resultado, boolean fallbackPdf) {
    }

    /**
     * Resultado positivo da declaração entregue (com overrides manuais recalculados).
     * Fallback: totais brutos do PDF quando não há tabela/parâmetros.
     */
    public BigDecimal extrairResultadoPositivoDeclaracao(IrpfDeclaracaoData data) {
        return extrairResultadoPositivo(data.getImpostoRestituir(), data.getSaldoImpostoPagar());
    }

    /**
     * Coluna C — valor da simulação (bloco 2): IMPOSTO A RESTITUIR ou SALDO DE IMPOSTO A PAGAR.
     * Espelha o valor exibido na aba anual; ignora campos zerados.
     */
    public BigDecimal calcularValorColunaC(IrpfDeclaracaoData data, ResultadoBloco2Simulacao bloco2) {
        return extrairResultadoPositivo(bloco2.restituir(), bloco2.saldoPagar());
    }

    public BigDecimal extrairResultadoPositivo(BigDecimal restituir, BigDecimal saldoPagar) {
        BigDecimal r = nvl(restituir);
        BigDecimal s = nvl(saldoPagar);
        if (r.compareTo(ZERO) > 0) {
            return r.setScale(2, RM);
        }
        if (s.compareTo(ZERO) > 0) {
            return s.setScale(2, RM);
        }
        return ZERO.setScale(2, RM);
    }

    /**
     * Origem do valor positivo exibido (colunas B/C): restituição ou saldo a pagar.
     * Retorna {@code null} quando ambos são zero.
     */
    public String extrairTipoResultadoPositivo(BigDecimal restituir, BigDecimal saldoPagar) {
        BigDecimal r = nvl(restituir);
        BigDecimal s = nvl(saldoPagar);
        if (r.compareTo(ZERO) > 0) {
            return ORIGEM_IMPOSTO_A_RESTITUIR;
        }
        if (s.compareTo(ZERO) > 0) {
            return ORIGEM_SALDO_IMPOSTO_A_PAGAR;
        }
        return null;
    }

    /**
     * Coluna D — principal a ser restituído pela PGFN.
     *
     * <p>Usa o resultado líquido com sinal (restituir = {@code +}, saldo a pagar = {@code −})
     * da declaração e da simulação. O impacto é o benefício obtido com o aproveitamento das
     * contribuições ({@code simNet − declNet}); só há impacto quando esse benefício é positivo.
     * Quando a simulação é igual ou pior, o principal é {@code 0} (sem impacto).</p>
     *
     * <p>Exemplos: decl restituir 1000 + sim saldo a pagar 194,77 → benefício negativo → 0;
     * decl saldo 1000 + sim restituir 2000 → 3000; decl saldo 1000 + sim saldo 500 → 500.</p>
     */
    public BigDecimal calcularPrincipal(
            BigDecimal valorDeclaracao,
            BigDecimal valorColunaC,
            IrpfDeclaracaoData data,
            ResultadoBloco2Simulacao bloco2) {
        ResultadoBloco2Simulacao blocoEntregue = new ResultadoBloco2Simulacao(
                valorPositivoOuZero(data.getImpostoRestituir()),
                valorPositivoOuZero(data.getSaldoImpostoPagar()),
                extrairResultadoPositivo(data.getImpostoRestituir(), data.getSaldoImpostoPagar()));
        return calcularPrincipal(blocoEntregue, bloco2);
    }

    public BigDecimal calcularPrincipal(ResultadoBloco2Simulacao blocoEntregue, ResultadoBloco2Simulacao bloco2) {
        BigDecimal declNet = valorPositivoOuZero(blocoEntregue.restituir())
                .subtract(valorPositivoOuZero(blocoEntregue.saldoPagar()));
        BigDecimal simNet = valorPositivoOuZero(bloco2.restituir())
                .subtract(valorPositivoOuZero(bloco2.saldoPagar()));
        return simNet.subtract(declNet).max(ZERO).setScale(2, RM);
    }

    public ResultadoBloco2Simulacao calcularResultadoBloco2Simulacao(
            IrpfDeclaracaoData data,
            BigDecimal prevComplPlanilha,
            List<IrTabelaTributacao> faixasTabela,
            IrParametrosAnuais paramsAno) {
        return calcularResultadoBloco2Simulacao(data, prevComplPlanilha, faixasTabela, paramsAno, null);
    }

    public ResultadoBloco2Simulacao calcularResultadoBloco2Simulacao(
            IrpfDeclaracaoData data,
            BigDecimal prevComplPlanilha,
            List<IrTabelaTributacao> faixasTabela,
            IrParametrosAnuais paramsAno,
            InformeRendimentosData informeRendimentos) {

        CalculoDestino calc = resultadoPorDestinoCalculator.calcular(
                data,
                DestinoAjusteIrpf.SIMULACAO,
                prevComplPlanilha,
                faixasTabela,
                paramsAno,
                informeRendimentos);
        return calc.resultado();
    }

    private BlocoSeguro calcularResultadoDeclaracaoEntregueSeguro(
            String ano,
            IrpfDeclaracaoData data,
            List<IrTabelaTributacao> faixasTabela,
            IrParametrosAnuais paramsAno,
            InformeRendimentosData informeRendimentos) {
        if (paramsAno == null || faixasTabela == null || faixasTabela.isEmpty()) {
            log.warn(
                    "Resumo Geral ano {}: parâmetros ou tabela ausentes — coluna B usa totais do PDF",
                    ano);
            return new BlocoSeguro(resultadoFallbackDeclaracao(data), true);
        }
        CalculoDestino calc = resultadoPorDestinoCalculator.calcular(
                data,
                DestinoAjusteIrpf.DECLARACAO_ENTREGUE,
                BigDecimal.ZERO,
                faixasTabela,
                paramsAno,
                informeRendimentos);
        return new BlocoSeguro(calc.resultado(), false);
    }

    public BigDecimal calcularResultadoSimulacaoPlanilha(
            IrpfDeclaracaoData data,
            BigDecimal prevComplPlanilha,
            List<IrTabelaTributacao> faixasTabela,
            IrParametrosAnuais paramsAno) {
        return calcularResultadoBloco2Simulacao(data, prevComplPlanilha, faixasTabela, paramsAno).valorPositivo();
    }

    private BlocoSeguro calcularResultadoBloco2SimulacaoSeguro(
            String ano,
            IrpfDeclaracaoData data,
            BigDecimal prevComplPlanilha,
            List<IrTabelaTributacao> faixasTabela,
            IrParametrosAnuais paramsAno,
            InformeRendimentosData informeRendimentos) {
        if (paramsAno == null || faixasTabela == null || faixasTabela.isEmpty()) {
            log.warn(
                    "Resumo Geral ano {}: parâmetros ou tabela de tributação ausentes — usando valores da declaração",
                    ano);
            return new BlocoSeguro(resultadoFallbackDeclaracao(data), true);
        }
        try {
            return new BlocoSeguro(calcularResultadoBloco2Simulacao(
                    data, prevComplPlanilha, faixasTabela, paramsAno, informeRendimentos), false);
        } catch (RuntimeException ex) {
            log.warn("Resumo Geral ano {}: falha no cálculo da simulação — fallback PDF: {}",
                    ano, ex.toString());
            return new BlocoSeguro(resultadoFallbackDeclaracao(data), true);
        }
    }

    private ResultadoBloco2Simulacao resultadoFallbackDeclaracao(IrpfDeclaracaoData data) {
        BigDecimal rest = valorPositivoOuZero(data.getImpostoRestituir());
        BigDecimal saldo = valorPositivoOuZero(data.getSaldoImpostoPagar());
        BigDecimal positivo = extrairResultadoPositivo(data.getImpostoRestituir(), data.getSaldoImpostoPagar());
        return new ResultadoBloco2Simulacao(
                rest.compareTo(ZERO) > 0 ? rest.setScale(2, RM) : ZERO.setScale(2, RM),
                saldo.compareTo(ZERO) > 0 ? saldo.setScale(2, RM) : ZERO.setScale(2, RM),
                positivo);
    }

    private BigDecimal valorPositivoOuZero(BigDecimal valor) {
        BigDecimal n = nvl(valor);
        return n.compareTo(ZERO) > 0 ? n : ZERO;
    }

    public ResultadoBloco2Simulacao calcularResultadoPositivoDeTotais(
            BigDecimal totalPago, BigDecimal totalDevido) {
        BigDecimal restituir = nvl(totalPago).subtract(nvl(totalDevido));
        BigDecimal saldoPagar = nvl(totalDevido).subtract(nvl(totalPago));
        if (restituir.compareTo(ZERO) > 0) {
            return new ResultadoBloco2Simulacao(
                    restituir.setScale(2, RM),
                    ZERO.setScale(2, RM),
                    restituir.setScale(2, RM));
        }
        BigDecimal saldoPositivo = saldoPagar.max(ZERO).setScale(2, RM);
        return new ResultadoBloco2Simulacao(
                ZERO.setScale(2, RM),
                saldoPositivo,
                saldoPositivo);
    }

    /**
     * Soma as linhas de imposto pago efetivas (respeita overrides aplicados em {@code data}).
     * Não usa {@code impostoPagoTotal} do PDF — evita ignorar ajustes manuais.
     */
    public BigDecimal calcularTotalImpostoPagoDeclaracao(IrpfDeclaracaoData data) {
        return IrpfResultadoPorDestinoCalculator.somarImpostoPagoLinhas(data);
    }

    /**
     * Soma IRRF + IRRF 13º das informações complementares judiciais do Informe de Rendimentos.
     */
    public BigDecimal somarIrrfDepositoJudicial(InformeRendimentosData informe) {
        if (informe == null || informe.getInformacoesComplementares() == null) {
            return ZERO.setScale(2, RM);
        }
        BigDecimal sum = ZERO;
        for (InformacaoComplementarJudiciaria info : informe.getInformacoesComplementares()) {
            if (info == null) {
                continue;
            }
            sum = sum.add(valorPositivoOuZero(info.getIrrf())).add(valorPositivoOuZero(info.getIrrf13()));
        }
        return sum.setScale(2, RM);
    }

    public String formatLabelDepositoJudicial(InformacaoComplementarJudiciaria info) {
        if (info == null) {
            return "Imposto Pago - Através de Depósito Judicial";
        }
        StringBuilder sb = new StringBuilder("Imposto Pago - Através de Depósito Judicial - Processo Jud ");
        sb.append(nullToEmpty(info.getNumeroProcesso()));
        if (info.getData() != null && !info.getData().isBlank()) {
            sb.append(" - ").append(info.getData().trim());
        }
        if (info.getCodigo() != null && !info.getCodigo().isBlank()) {
            sb.append(" - ").append(info.getCodigo().trim());
        }
        if (info.getVaraOuLocal() != null && !info.getVaraOuLocal().isBlank()) {
            sb.append(" - ").append(info.getVaraOuLocal().trim());
        }
        return sb.toString();
    }

    private static String nullToEmpty(String s) {
        return s != null ? s.trim() : "";
    }

    public record TotaisResumoGeral(
            BigDecimal totalPrincipal,
            BigDecimal totalCorrecao,
            BigDecimal totalPrincipalMaisCorrecao,
            BigDecimal honorarios,
            BigDecimal valorReceber) {
    }

    public TotaisResumoGeral calcularTotais(List<ExcelResumoGeralLinhaDTO> linhas) {
        return calcularTotais(linhas, PERCENTUAL_HONORARIOS_DEFAULT);
    }

    public TotaisResumoGeral calcularTotais(List<ExcelResumoGeralLinhaDTO> linhas, BigDecimal percentualFracao) {
        BigDecimal fracao = percentualFracao != null ? percentualFracao : PERCENTUAL_HONORARIOS_DEFAULT;
        BigDecimal totalD = ZERO;
        BigDecimal totalF = ZERO;
        BigDecimal totalG = ZERO;
        for (ExcelResumoGeralLinhaDTO linha : linhas) {
            totalD = totalD.add(nvl(linha.getPrincipal()));
            totalF = totalF.add(nvl(linha.getValorCorrecao()));
            totalG = totalG.add(nvl(linha.getPrincipalMaisCorrecao()));
        }
        totalD = totalD.setScale(2, RM);
        totalF = totalF.setScale(2, RM);
        totalG = totalG.setScale(2, RM);
        BigDecimal honorarios = totalG.multiply(fracao).setScale(2, RM);
        BigDecimal valorReceber = totalG.subtract(honorarios).setScale(2, RM);
        return new TotaisResumoGeral(totalD, totalF, totalG, honorarios, valorReceber);
    }

    private BigDecimal nvl(BigDecimal v) {
        return v != null ? v : ZERO;
    }
}

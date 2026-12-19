package br.com.verticelabs.pdfprocessor.application.painel;

import java.math.BigDecimal;
import java.util.List;

public final class PainelRespostas {

    private PainelRespostas() {
    }

    public record Status(
            boolean emAndamento,
            int processados,
            int total,
            String iniciadoEm,
            String finalizadoEm,
            String erro,
            String clienteAtual) {
    }

    public record Kpis(
            BigDecimal liquido,
            BigDecimal bruto,
            BigDecimal correcao,
            BigDecimal principal,
            BigDecimal honorarios,
            long comImpacto,
            long semImpacto,
            long semEstudo,
            String atualizadoEm,
            String dataPagamentoSelic,
            boolean vazio,
            boolean recorte) {
    }

    public record AnoItem(int ano, BigDecimal principal, BigDecimal correcao, BigDecimal liquido) {
    }

    public record PorAno(List<AnoItem> anos, boolean recorte) {
    }

    public record Composicao(
            BigDecimal principal,
            BigDecimal correcao,
            BigDecimal honorarios,
            BigDecimal liquido,
            BigDecimal bruto,
            boolean recorte) {
    }

    public record RankingItem(
            String personId,
            String nome,
            String cpf,
            String empresa,
            BigDecimal liquido,
            BigDecimal bruto,
            BigDecimal honorarios,
            BigDecimal participacao,
            boolean validado,
            boolean comImpacto) {
    }

    public record Ranking(List<RankingItem> itens, int page, int size, long total, boolean recorte) {
    }

    public record Pipeline(BigDecimal liquidoValidado, BigDecimal liquidoNaoValidado, boolean recorte) {
    }

    public record Alertas(long clientesComErro, long clientesRevisaoOuRejeicao, long linhasFallback) {
    }

    public record Mediana(BigDecimal mediana, BigDecimal ticketMedio, long clientesComImpacto) {
    }

    public record Concentracao(BigDecimal top5, BigDecimal top10, BigDecimal top20, BigDecimal liquidoTotal) {
    }

    public record EmpresaItem(String empresaId, String sigla, String nome, BigDecimal liquido, long clientes) {
    }

    public record PorEmpresa(List<EmpresaItem> empresas, boolean recorte) {
    }

    public record TipoItem(String tipo, BigDecimal liquido, long linhas) {
    }

    public record PorTipo(List<TipoItem> declaracao, List<TipoItem> tributacao, String aviso) {
    }

    public record FunilItem(String status, String rotulo, long total) {
    }

    public record Funil(List<FunilItem> status, long ativos, long inativos) {
    }

    public record ContagemItem(String chave, long total) {
    }

    public record FilaPdf(List<ContagemItem> porStatus, List<ContagemItem> porTipo) {
    }

    public record CoberturaItem(String mes, long documentos) {
    }

    public record Cobertura(List<CoberturaItem> meses) {
    }

    public record SomaItem(String chave, String descricao, BigDecimal total) {
    }

    public record Somas(List<SomaItem> itens, BigDecimal total) {
    }
}

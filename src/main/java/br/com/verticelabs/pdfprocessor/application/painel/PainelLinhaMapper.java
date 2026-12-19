package br.com.verticelabs.pdfprocessor.application.painel;

import br.com.verticelabs.pdfprocessor.application.excel.ResumoGeralMontagemResult;
import br.com.verticelabs.pdfprocessor.domain.model.EstudoResumoAno;
import br.com.verticelabs.pdfprocessor.domain.model.IrpfDeclaracaoData;
import br.com.verticelabs.pdfprocessor.domain.model.Person;
import br.com.verticelabs.pdfprocessor.domain.model.PersonStatus;
import br.com.verticelabs.pdfprocessor.infrastructure.excel.ExcelResumoGeralHelper;
import br.com.verticelabs.pdfprocessor.infrastructure.excel.ExcelResumoGeralLinhaDTO;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Copia as linhas do Resumo Geral e reparte honorários com a mesma fração do cliente.
 * O último ano absorve o centavo para a soma bater com {@link ExcelResumoGeralHelper#calcularTotais}.
 */
public final class PainelLinhaMapper {

    private static final RoundingMode RM = RoundingMode.HALF_UP;

    private PainelLinhaMapper() {
    }

    public static List<EstudoResumoAno> mapear(Person person, ResumoGeralMontagemResult montagem) {
        if (person == null || montagem == null || montagem.linhas() == null || montagem.linhas().isEmpty()) {
            return List.of();
        }
        var config = montagem.honorariosConfig();
        BigDecimal fracao = config != null && config.percentualFracao() != null
                ? config.percentualFracao()
                : ExcelResumoGeralHelper.PERCENTUAL_HONORARIOS_DEFAULT;
        BigDecimal exibicao = config != null ? config.percentualExibicao() : new BigDecimal("12");
        String sigla = config != null ? vazio(config.empresaSigla()) : "";
        String empresaNome = config != null ? vazio(config.empresaNome()) : "";

        Instant agora = Instant.now();
        String status = PersonStatus.fromNullable(person.getStatus()).name();
        List<EstudoResumoAno> linhas = new ArrayList<>();
        for (ExcelResumoGeralLinhaDTO linha : montagem.linhas()) {
            Integer ano = ano(linha.getAnoCalendario());
            if (ano == null) {
                continue;
            }
            IrpfDeclaracaoData ir = montagem.irpfDeclaracoesAlinhadas() == null
                    ? null
                    : montagem.irpfDeclaracoesAlinhadas().get(linha.getAnoCalendario());
            linhas.add(EstudoResumoAno.builder()
                    .id(person.getId() + ":" + ano)
                    .tenantId(person.getTenantId())
                    .personId(person.getId())
                    .cpf(person.getCpf())
                    .nome(person.getNome())
                    .anoCalendario(ano)
                    .valorDeclaracao(nvl(linha.getValorDeclaracao()))
                    .valorSimulacao(nvl(linha.getValorSimulacao()))
                    .principal(nvl(linha.getPrincipal()))
                    .selicAcumulada(nvl(linha.getSelicAcumulada()))
                    .valorCorrecao(nvl(linha.getValorCorrecao()))
                    .principalMaisCorrecao(nvl(linha.getPrincipalMaisCorrecao()))
                    .observacao(linha.getObservacao())
                    .origemValorDeclaracao(linha.getOrigemValorDeclaracao())
                    .origemValorSimulacao(linha.getOrigemValorSimulacao())
                    .dataVencimento(linha.getDataVencimento())
                    .dataPagamentoSelic(montagem.dataPagamentoSelic())
                    .percentualFracao(fracao)
                    .percentualExibicao(exibicao)
                    .empresaId(person.getEmpresaId())
                    .empresaSigla(sigla)
                    .empresaNome(empresaNome)
                    .tipoDeclaracao(ir == null ? null : ir.getTipoDeclaracao())
                    .tipoTributacao(ir == null ? null : ir.getTipoTributacao())
                    .fallbackPdf(linha.isFallbackPdf())
                    .ajusteManual(ajusteManual(ir))
                    .status(status)
                    .validado(Boolean.TRUE.equals(person.getValidado()))
                    .ativo(person.getAtivo() == null || person.getAtivo())
                    .calculadoEm(agora)
                    .build());
        }
        var totais = montagem.totais();
        BigDecimal honorarios = totais != null ? nvl(totais.honorarios()) : BigDecimal.ZERO;
        BigDecimal liquido = totais != null ? nvl(totais.valorReceber()) : BigDecimal.ZERO;
        distribuir(linhas, fracao, honorarios, liquido);
        return linhas;
    }

    public static void distribuir(
            List<EstudoResumoAno> linhas,
            BigDecimal fracao,
            BigDecimal honorariosOficial,
            BigDecimal liquidoOficial) {
        if (linhas == null || linhas.isEmpty()) {
            return;
        }
        linhas.sort(Comparator.comparing(EstudoResumoAno::getAnoCalendario, Comparator.nullsLast(Comparator.naturalOrder())));
        BigDecimal fracaoEfetiva = fracao != null ? fracao : ExcelResumoGeralHelper.PERCENTUAL_HONORARIOS_DEFAULT;
        BigDecimal acumHonorarios = BigDecimal.ZERO;
        BigDecimal acumLiquido = BigDecimal.ZERO;
        for (int i = 0; i < linhas.size(); i++) {
            EstudoResumoAno linha = linhas.get(i);
            boolean ultima = i == linhas.size() - 1;
            BigDecimal bruto = nvl(linha.getPrincipalMaisCorrecao());
            BigDecimal honorarios;
            BigDecimal liquido;
            if (!ultima) {
                honorarios = bruto.multiply(fracaoEfetiva).setScale(2, RM);
                liquido = bruto.subtract(honorarios).setScale(2, RM);
                acumHonorarios = acumHonorarios.add(honorarios);
                acumLiquido = acumLiquido.add(liquido);
            } else {
                honorarios = nvl(honorariosOficial).subtract(acumHonorarios).setScale(2, RM);
                liquido = nvl(liquidoOficial).subtract(acumLiquido).setScale(2, RM);
            }
            linha.setHonorariosAno(honorarios);
            linha.setLiquidoAno(liquido);
        }
    }

    static boolean ajusteManual(IrpfDeclaracaoData data) {
        if (data == null) {
            return false;
        }
        if (data.getAjustesManuais() != null && !data.getAjustesManuais().isEmpty()) {
            return true;
        }
        return data.getAjusteSimulacaoRendimentosPjTitular() != null
                || data.getAjusteSimulacaoImpostoDepositoJudicialCivel() != null
                || data.getAjusteSimulacaoPrevOficialPublica() != null
                || data.getAjusteSimulacaoPrevOficialRra() != null
                || data.getAjusteSimulacaoPrevComplementar() != null;
    }

    private static Integer ano(String texto) {
        if (texto == null || texto.isBlank()) {
            return null;
        }
        try {
            return Integer.valueOf(texto.trim());
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static BigDecimal nvl(BigDecimal valor) {
        return valor != null ? valor : BigDecimal.ZERO;
    }

    private static String vazio(String texto) {
        return texto != null ? texto : "";
    }
}

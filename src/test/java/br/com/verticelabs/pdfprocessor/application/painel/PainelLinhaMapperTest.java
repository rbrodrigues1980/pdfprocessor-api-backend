package br.com.verticelabs.pdfprocessor.application.painel;

import br.com.verticelabs.pdfprocessor.application.empresas.EmpresaHonorariosResolver;
import br.com.verticelabs.pdfprocessor.application.excel.ResumoGeralMontagemResult;
import br.com.verticelabs.pdfprocessor.domain.model.EstudoResumoAno;
import br.com.verticelabs.pdfprocessor.domain.model.Person;
import br.com.verticelabs.pdfprocessor.infrastructure.excel.ExcelResumoGeralHelper;
import br.com.verticelabs.pdfprocessor.infrastructure.excel.ExcelResumoGeralLinhaDTO;
import br.com.verticelabs.pdfprocessor.infrastructure.excel.ExcelResumoGeralTestSupport;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PainelLinhaMapperTest {

    private final ExcelResumoGeralHelper helper = ExcelResumoGeralTestSupport.novoResumoHelper();

    @Test
    void somaDasLinhasBateComTotaisDoResumoNoMesmoDia() {
        LocalDate pagamento = LocalDate.of(2026, 12, 18);
        BigDecimal fracao = new BigDecimal("0.12");
        List<ExcelResumoGeralLinhaDTO> linhas = List.of(
                linha("2018", "8.00", "2.05", "10.05"),
                linha("2019", "8.00", "2.05", "10.05"));
        ExcelResumoGeralHelper.TotaisResumoGeral totais = helper.calcularTotais(linhas, fracao);

        List<EstudoResumoAno> materializadas = PainelLinhaMapper.mapear(pessoa(), montagem(linhas, fracao, totais, pagamento));

        assertEquals(pagamento, materializadas.get(0).getDataPagamentoSelic());
        assertEquals(pagamento, materializadas.get(1).getDataPagamentoSelic());
        assertEquals(0, somar(materializadas, EstudoResumoAno::getPrincipal).compareTo(totais.totalPrincipal()));
        assertEquals(0, somar(materializadas, EstudoResumoAno::getValorCorrecao).compareTo(totais.totalCorrecao()));
        assertEquals(0, somar(materializadas, EstudoResumoAno::getPrincipalMaisCorrecao).compareTo(totais.totalPrincipalMaisCorrecao()));
        assertEquals(0, somar(materializadas, EstudoResumoAno::getHonorariosAno).compareTo(totais.honorarios()));
        assertEquals(0, somar(materializadas, EstudoResumoAno::getLiquidoAno).compareTo(totais.valorReceber()));
        assertEquals(0, somar(materializadas, EstudoResumoAno::getLiquidoAno)
                .compareTo(somar(materializadas, EstudoResumoAno::getPrincipalMaisCorrecao)
                        .subtract(somar(materializadas, EstudoResumoAno::getHonorariosAno))));
    }

    @Test
    void clienteSemLinhaNaoGeraDocumentoDeSemImpacto() {
        ExcelResumoGeralHelper.TotaisResumoGeral totais = helper.calcularTotais(List.of(), new BigDecimal("0.12"));
        List<EstudoResumoAno> materializadas = PainelLinhaMapper.mapear(
                pessoa(), montagem(List.of(), new BigDecimal("0.12"), totais, LocalDate.of(2026, 12, 18)));

        assertTrue(materializadas.isEmpty());
    }

    private static ExcelResumoGeralLinhaDTO linha(String ano, String principal, String correcao, String bruto) {
        return ExcelResumoGeralLinhaDTO.builder()
                .anoCalendario(ano)
                .valorDeclaracao(new BigDecimal(principal))
                .valorSimulacao(new BigDecimal(bruto))
                .principal(new BigDecimal(principal))
                .selicAcumulada(BigDecimal.ONE)
                .valorCorrecao(new BigDecimal(correcao))
                .principalMaisCorrecao(new BigDecimal(bruto))
                .observacao(ExcelResumoGeralHelper.OBS_IMPACTO)
                .dataVencimento(LocalDate.of(Integer.parseInt(ano) + 1, 4, 30))
                .build();
    }

    private static Person pessoa() {
        return Person.builder()
                .id("pessoa-1")
                .tenantId("tenant-1")
                .cpf("00000000000")
                .nome("Cliente Prova")
                .ativo(true)
                .validado(false)
                .build();
    }

    private static ResumoGeralMontagemResult montagem(
            List<ExcelResumoGeralLinhaDTO> linhas,
            BigDecimal fracao,
            ExcelResumoGeralHelper.TotaisResumoGeral totais,
            LocalDate pagamento) {
        return new ResumoGeralMontagemResult(
                linhas,
                new EmpresaHonorariosResolver.HonorariosConfig(
                        fracao, new BigDecimal("12"), "EMP", "Empresa", "Contratuais"),
                totais,
                Map.of(),
                Map.of(),
                Map.of(),
                Map.of(),
                Map.of(),
                pagamento,
                LocalDateTime.of(2026, 12, 18, 9, 0));
    }

    private static BigDecimal somar(
            List<EstudoResumoAno> linhas,
            java.util.function.Function<EstudoResumoAno, BigDecimal> campo) {
        return linhas.stream().map(campo).reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}

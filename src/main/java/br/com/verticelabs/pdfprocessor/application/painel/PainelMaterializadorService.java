package br.com.verticelabs.pdfprocessor.application.painel;

import br.com.verticelabs.pdfprocessor.application.excel.ResumoGeralMontagemResult;
import br.com.verticelabs.pdfprocessor.application.excel.ResumoGeralUseCase;
import br.com.verticelabs.pdfprocessor.application.selic.TaxaSelicService;
import br.com.verticelabs.pdfprocessor.domain.exceptions.NoEntriesFoundException;
import br.com.verticelabs.pdfprocessor.domain.model.EstudoResumoAno;
import br.com.verticelabs.pdfprocessor.domain.model.Person;
import br.com.verticelabs.pdfprocessor.domain.repository.EstudoResumoAnoRepository;
import br.com.verticelabs.pdfprocessor.infrastructure.excel.ExcelResumoGeralHelper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

@Slf4j
@Service
@RequiredArgsConstructor
public class PainelMaterializadorService {

    static final ZoneId FUSO = ZoneId.of("America/Sao_Paulo");
    private static final RoundingMode RM = RoundingMode.HALF_UP;

    private final ResumoGeralUseCase resumoGeralUseCase;
    private final EstudoResumoAnoRepository estudoRepository;
    private final TaxaSelicService taxaSelicService;

    public Mono<Void> materializar(Person person) {
        if (person == null || person.getId() == null) {
            return Mono.empty();
        }
        // Mono<Void> completa vazio. switchIfEmpty depois do save apagava a linha recém-gravada.
        return resumoGeralUseCase.montarForAuthorizedPerson(person)
                .map(Optional::of)
                .defaultIfEmpty(Optional.empty())
                .flatMap(achou -> achou
                        .map(bundle -> substituir(person, bundle.montagem()))
                        .orElseGet(() -> apagar(person.getId())))
                .onErrorResume(NoEntriesFoundException.class, ex -> apagar(person.getId()))
                .onErrorResume(IllegalArgumentException.class, ex -> {
                    String mensagem = ex.getMessage() == null ? "" : ex.getMessage().toLowerCase();
                    if (mensagem.contains("nenhuma entrada") || mensagem.contains("nenhum")) {
                        return apagar(person.getId());
                    }
                    return Mono.error(ex);
                });
    }

    /**
     * Recalcula só a correção das linhas cuja SELIC não é do mês corrente.
     * Não simula o IR de novo.
     */
    public Mono<Void> atualizarCorrecaoDefasada() {
        YearMonth mes = YearMonth.now(FUSO);
        return estudoRepository.findComPrincipalESelicForaDoMes(mes.atDay(1), mes.atEndOfMonth())
                .map(EstudoResumoAno::getPersonId)
                .distinct()
                .concatMap(this::atualizarPessoa)
                .then();
    }

    private Mono<Void> substituir(Person person, ResumoGeralMontagemResult montagem) {
        List<EstudoResumoAno> linhas = PainelLinhaMapper.mapear(person, montagem);
        List<Integer> anos = linhas.stream()
                .map(EstudoResumoAno::getAnoCalendario)
                .filter(Objects::nonNull)
                .toList();
        return Flux.fromIterable(linhas)
                .concatMap(estudoRepository::save)
                .then(estudoRepository.deleteByPersonIdAndAnoCalendarioNotIn(person.getId(), anos));
    }

    private Mono<Void> apagar(String personId) {
        return estudoRepository.deleteByPersonId(personId);
    }

    private Mono<Void> atualizarPessoa(String personId) {
        return estudoRepository.findByPersonId(personId)
                .collectList()
                .flatMap(linhas -> {
                    if (linhas.isEmpty()) {
                        return Mono.empty();
                    }
                    LocalDate hoje = LocalDate.now(FUSO);
                    return Flux.fromIterable(linhas)
                            .concatMap(linha -> atualizarLinha(linha, hoje))
                            .collectList()
                            .flatMap(atualizadas -> {
                                rebalancear(atualizadas, hoje);
                                return Flux.fromIterable(atualizadas)
                                        .concatMap(estudoRepository::save)
                                        .then();
                            });
                });
    }

    private Mono<EstudoResumoAno> atualizarLinha(EstudoResumoAno linha, LocalDate hoje) {
        if (!defasada(linha, hoje) || nvl(linha.getPrincipal()).compareTo(BigDecimal.ZERO) <= 0) {
            return Mono.just(linha);
        }
        if (linha.getDataVencimento() == null) {
            linha.setDataPagamentoSelic(hoje);
            return Mono.just(linha);
        }
        return taxaSelicService.calcularSelicReceitaFederal(
                        linha.getDataVencimento(), hoje, linha.getPrincipal())
                .map(selic -> {
                    BigDecimal principal = nvl(linha.getPrincipal());
                    BigDecimal corrigido = selic.valorCorrigido() != null ? selic.valorCorrigido() : principal;
                    BigDecimal correcao = corrigido.subtract(principal).max(BigDecimal.ZERO).setScale(2, RM);
                    linha.setSelicAcumulada(selic.taxaTotalAcumulada() != null
                            ? selic.taxaTotalAcumulada()
                            : BigDecimal.ZERO);
                    linha.setValorCorrecao(correcao);
                    linha.setPrincipalMaisCorrecao(principal.add(correcao).setScale(2, RM));
                    linha.setDataPagamentoSelic(hoje);
                    return linha;
                })
                .onErrorResume(ex -> {
                    log.warn("Painel: SELIC não atualizada para pessoa {} ano {}: {}",
                            linha.getPersonId(), linha.getAnoCalendario(), ex.toString());
                    return Mono.just(linha);
                });
    }

    private void rebalancear(List<EstudoResumoAno> linhas, LocalDate hoje) {
        BigDecimal fracao = linhas.stream()
                .map(EstudoResumoAno::getPercentualFracao)
                .filter(valor -> valor != null)
                .findFirst()
                .orElse(ExcelResumoGeralHelper.PERCENTUAL_HONORARIOS_DEFAULT);
        BigDecimal bruto = BigDecimal.ZERO;
        for (EstudoResumoAno linha : linhas) {
            bruto = bruto.add(nvl(linha.getPrincipalMaisCorrecao()));
        }
        bruto = bruto.setScale(2, RM);
        BigDecimal honorarios = bruto.multiply(fracao).setScale(2, RM);
        BigDecimal liquido = bruto.subtract(honorarios).setScale(2, RM);
        PainelLinhaMapper.distribuir(linhas, fracao, honorarios, liquido);
        Instant agora = Instant.now();
        for (EstudoResumoAno linha : linhas) {
            linha.setCalculadoEm(agora);
            if (linha.getDataPagamentoSelic() == null) {
                linha.setDataPagamentoSelic(hoje);
            }
        }
    }

    private boolean defasada(EstudoResumoAno linha, LocalDate hoje) {
        if (linha.getDataPagamentoSelic() == null) {
            return true;
        }
        YearMonth daLinha = YearMonth.from(linha.getDataPagamentoSelic());
        return !daLinha.equals(YearMonth.from(hoje));
    }

    private static BigDecimal nvl(BigDecimal valor) {
        return valor != null ? valor : BigDecimal.ZERO;
    }
}

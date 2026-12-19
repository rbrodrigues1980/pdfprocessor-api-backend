package br.com.verticelabs.pdfprocessor.domain.repository;

import br.com.verticelabs.pdfprocessor.domain.model.EstudoResumoAno;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.LocalDate;
import java.util.Collection;

public interface EstudoResumoAnoRepository {

    Mono<EstudoResumoAno> save(EstudoResumoAno linha);

    Mono<Void> deleteByPersonId(String personId);

    /**
     * Remove anos que saíram do resumo depois que as linhas novas já foram gravadas.
     * Lista vazia apaga todas as linhas da pessoa.
     */
    Mono<Void> deleteByPersonIdAndAnoCalendarioNotIn(String personId, Collection<Integer> anosMantidos);

    Flux<EstudoResumoAno> findByPersonId(String personId);

    /**
     * Linhas com principal positivo cuja SELIC não foi calculada no mês informado.
     */
    Flux<EstudoResumoAno> findComPrincipalESelicForaDoMes(LocalDate inicioMes, LocalDate fimMes);
}

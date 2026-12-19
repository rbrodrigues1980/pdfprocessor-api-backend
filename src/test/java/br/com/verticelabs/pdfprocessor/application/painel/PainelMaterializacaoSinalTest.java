package br.com.verticelabs.pdfprocessor.application.painel;

import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PainelMaterializacaoSinalTest {

    @Test
    void saveQueCompletaVazioNaoPodeCairNoApagar() {
        AtomicInteger apagou = new AtomicInteger();

        Mono<Void> fluxo = Mono.just("linha")
                .map(Optional::of)
                .defaultIfEmpty(Optional.empty())
                .flatMap(achou -> achou
                        .<Mono<Void>>map(linha -> Mono.empty())
                        .orElseGet(() -> Mono.fromRunnable(apagou::incrementAndGet)));

        StepVerifier.create(fluxo).verifyComplete();
        assertEquals(0, apagou.get());
    }

    @Test
    void semLinhaApaga() {
        AtomicInteger apagou = new AtomicInteger();

        Mono<Void> fluxo = Mono.<String>empty()
                .map(Optional::of)
                .defaultIfEmpty(Optional.empty())
                .flatMap(achou -> achou
                        .<Mono<Void>>map(linha -> Mono.empty())
                        .orElseGet(() -> Mono.fromRunnable(apagou::incrementAndGet)));

        StepVerifier.create(fluxo).verifyComplete();
        assertEquals(1, apagou.get());
    }
}

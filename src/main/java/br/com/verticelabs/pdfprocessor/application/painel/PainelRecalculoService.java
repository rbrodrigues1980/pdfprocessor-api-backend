package br.com.verticelabs.pdfprocessor.application.painel;

import br.com.verticelabs.pdfprocessor.domain.model.Person;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;

@Slf4j
@Service
@RequiredArgsConstructor
public class PainelRecalculoService {

    private final PainelEscopoService escopoService;
    private final PainelEstudoFila fila;
    private final ReactiveMongoTemplate mongoTemplate;
    private final PainelMaterializadorService materializador;

    private final AtomicInteger processados = new AtomicInteger();
    private final AtomicInteger total = new AtomicInteger();
    private volatile boolean emAndamento;
    private volatile Instant iniciadoEm;
    private volatile Instant finalizadoEm;
    private volatile String erro;
    private volatile String clienteAtual;

    public Mono<PainelRespostas.Status> iniciar() {
        if (emAndamento) {
            return Mono.just(snapshot());
        }
        return escopoService.escopo().map(this::disparar);
    }

    /**
     * Mesmo lote do botão, para a carteira inteira, sem sessão de usuário.
     * Se já houver lote, não começa outro.
     */
    public void iniciarAgendado() {
        if (emAndamento) {
            log.info("Painel: recálculo agendado ignorado, já existe lote em andamento");
            return;
        }
        escopoService.escopoCarteira().subscribe(
                escopo -> {
                    PainelRespostas.Status status = disparar(escopo);
                    log.info("Painel: recálculo agendado {}", status.emAndamento() ? "iniciado" : "já em andamento");
                },
                ex -> log.warn("Painel: recálculo agendado não começou: {}", ex.toString()));
    }

    private PainelRespostas.Status disparar(PainelEscopo escopo) {
        synchronized (this) {
            if (emAndamento) {
                return snapshot();
            }
            emAndamento = true;
            processados.set(0);
            total.set(0);
            erro = null;
            clienteAtual = "Preparando a lista de clientes";
            iniciadoEm = Instant.now();
            finalizadoEm = null;
            fila.enfileirar(processar(escopo).doFinally(sinal -> {
                emAndamento = false;
                finalizadoEm = Instant.now();
            }));
            return snapshot();
        }
    }

    public Mono<PainelRespostas.Status> status() {
        return escopoService.escopo().thenReturn(snapshot());
    }

    private Mono<Void> processar(PainelEscopo escopo) {
        if (escopo.semAcesso()) {
            return Mono.empty();
        }
        Query query = new Query();
        Criteria tenant = escopo.criterioTenant();
        if (tenant != null) {
            query.addCriteria(tenant);
        }
        return mongoTemplate.find(query, Person.class)
                .collectList()
                .flatMap(pessoas -> {
                    total.set(pessoas.size());
                    log.info("Painel: recálculo de {} clientes", pessoas.size());
                    return Flux.fromIterable(pessoas)
                            .concatMap(this::umCliente)
                            .then();
                })
                .onErrorResume(ex -> {
                    erro = ex.getMessage();
                    log.warn("Painel: lote interrompido: {}", ex.toString());
                    return Mono.empty();
                });
    }

    private Mono<Void> umCliente(Person person) {
        int ordem = processados.incrementAndGet();
        clienteAtual = person.getNome() != null ? person.getNome() : person.getCpf();
        log.info("Painel: {}/{} {}", ordem, total.get(), clienteAtual);
        return materializador.materializar(person)
                .onErrorResume(ex -> {
                    log.warn("Painel: cliente {} não materializado: {}", person.getId(), ex.toString());
                    return Mono.empty();
                });
    }

    private PainelRespostas.Status snapshot() {
        return new PainelRespostas.Status(
                emAndamento,
                processados.get(),
                total.get(),
                iniciadoEm == null ? null : iniciadoEm.toString(),
                finalizadoEm == null ? null : finalizadoEm.toString(),
                erro,
                clienteAtual);
    }
}

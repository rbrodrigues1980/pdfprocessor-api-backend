package br.com.verticelabs.pdfprocessor.application.painel;

import br.com.verticelabs.pdfprocessor.domain.repository.PersonRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Uma materialização por vez. Documento, pessoa, lote e SELIC não se sobrepõem.
 */
@Slf4j
@Service
public class PainelEstudoFila {

    private final PainelMaterializadorService materializador;
    private final PersonRepository personRepository;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "painel-estudo");
        thread.setDaemon(true);
        return thread;
    });
    private final Queue<Runnable> fila = new ConcurrentLinkedQueue<>();
    private final AtomicBoolean executando = new AtomicBoolean(false);
    private final Set<String> pessoasNaFila = ConcurrentHashMap.newKeySet();
    private final Set<String> pessoasRepetir = ConcurrentHashMap.newKeySet();
    private final Set<String> cpfsNaFila = ConcurrentHashMap.newKeySet();
    private final Set<String> cpfsRepetir = ConcurrentHashMap.newKeySet();

    public PainelEstudoFila(PainelMaterializadorService materializador, PersonRepository personRepository) {
        this.materializador = materializador;
        this.personRepository = personRepository;
    }

    public void enfileirarPessoa(String personId) {
        if (personId == null || personId.isBlank()) {
            return;
        }
        if (!pessoasNaFila.add(personId)) {
            pessoasRepetir.add(personId);
            return;
        }
        enfileirar(personRepository.findById(personId)
                .flatMap(materializador::materializar)
                .then()
                .doFinally(sinal -> {
                    pessoasNaFila.remove(personId);
                    if (pessoasRepetir.remove(personId)) {
                        enfileirarPessoa(personId);
                    }
                }));
    }

    public void enfileirarPorCpf(String tenantId, String cpf) {
        if (tenantId == null || tenantId.isBlank() || cpf == null || cpf.isBlank()) {
            return;
        }
        String chave = tenantId + "|" + cpf;
        if (!cpfsNaFila.add(chave)) {
            cpfsRepetir.add(chave);
            return;
        }
        enfileirar(personRepository.findByTenantIdAndCpf(tenantId, cpf)
                .flatMap(materializador::materializar)
                .then()
                .doFinally(sinal -> {
                    cpfsNaFila.remove(chave);
                    if (cpfsRepetir.remove(chave)) {
                        enfileirarPorCpf(tenantId, cpf);
                    }
                }));
    }

    public void enfileirar(Mono<Void> trabalho) {
        if (trabalho == null) {
            return;
        }
        fila.add(() -> {
            try {
                trabalho.block(Duration.ofHours(2));
            } catch (Exception ex) {
                log.warn("Painel: falha ao materializar: {}", ex.toString());
            }
        });
        disparar();
    }

    public void enfileirarCorrecaoSelic() {
        enfileirar(materializador.atualizarCorrecaoDefasada());
    }

    private void disparar() {
        if (!executando.compareAndSet(false, true)) {
            return;
        }
        executor.execute(this::loop);
    }

    private void loop() {
        try {
            Runnable proximo;
            while ((proximo = fila.poll()) != null) {
                proximo.run();
            }
        } finally {
            executando.set(false);
            if (!fila.isEmpty()) {
                disparar();
            }
        }
    }
}

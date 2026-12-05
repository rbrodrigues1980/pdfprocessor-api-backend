package br.com.verticelabs.pdfprocessor.infrastructure.config;

import br.com.verticelabs.pdfprocessor.domain.repository.RubricaRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.Map;

/**
 * Migra as rubricas que antes exigiam código+descrição via mapa hardcoded
 * para o flag configurável {@code exigirCodigoEDescricao}.
 * Também corrige a descrição do 4432 para a string esperada nos PDFs.
 */
@Slf4j
@Component
@RequiredArgsConstructor
@Order(3)
public class RubricaExigirCodigoDescricaoMigrationInitializer {

    private static final Map<String, String> RUBRICAS_LEGADAS = Map.ofEntries(
            Map.entry("3396", "REP TAXA ADMINISTRATIVA BUA NOVO PLANO"),
            Map.entry("4432", "FUNCEF CONTR. EQUACIONAMENTO2 SALDADO"),
            Map.entry("4436", "FUNCEF CONTRIB EQU SALDADO 02 GRT NATAL"),
            Map.entry("4326", "IMPOSTO RENDA ACAO JUDICIAL"),
            Map.entry("4327", "IMPOSTO DE RENDA - DEP JUDICIAL"),
            Map.entry("4426", "IR AB. AN. FUNCEF AC. JUDIC")
    );

    private static final String CODIGO_4432 = "4432";
    private static final String DESCRICAO_ANTIGA_4432 = "FUNCEF CONTRIB EQU SALDADO 02";

    private final RubricaRepository rubricaRepository;

    @EventListener(ApplicationReadyEvent.class)
    public void migrate() {
        Flux.fromIterable(RUBRICAS_LEGADAS.entrySet())
                .concatMap(entry -> migrarRubrica(entry.getKey(), entry.getValue()))
                .then()
                .subscribe(
                        v -> log.info("Migração exigirCodigoEDescricao concluída"),
                        e -> log.error("Erro na migração exigirCodigoEDescricao", e));
    }

    private Mono<Void> migrarRubrica(String codigo, String descricaoEsperada) {
        return rubricaRepository.findByCodigo(codigo)
                .switchIfEmpty(Mono.defer(() -> {
                    log.warn(
                            "Rubrica {} não encontrada para migração exigirCodigoEDescricao — cadastre manualmente se necessário",
                            codigo
                    );
                    return Mono.empty();
                }))
                .flatMap(rubrica -> {
                    boolean precisaFlag = !Boolean.TRUE.equals(rubrica.getExigirCodigoEDescricao());
                    boolean precisaDescricao4432 = CODIGO_4432.equals(codigo)
                            && DESCRICAO_ANTIGA_4432.equals(rubrica.getDescricao());

                    if (!precisaFlag && !precisaDescricao4432) {
                        return Mono.empty();
                    }

                    if (precisaFlag) {
                        rubrica.setExigirCodigoEDescricao(true);
                    }
                    if (precisaDescricao4432) {
                        rubrica.setDescricao(descricaoEsperada);
                    }

                    log.info(
                            "Migrando rubrica {}: exigirCodigoEDescricao={}, descricao={}",
                            codigo,
                            rubrica.getExigirCodigoEDescricao(),
                            rubrica.getDescricao()
                    );
                    return rubricaRepository.save(rubrica).then();
                });
    }

    /** Exposto para testes / documentação da lista migrada. */
    static List<String> codigosMigrados() {
        return List.copyOf(RUBRICAS_LEGADAS.keySet());
    }
}

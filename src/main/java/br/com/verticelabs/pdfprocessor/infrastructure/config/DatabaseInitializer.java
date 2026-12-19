package br.com.verticelabs.pdfprocessor.infrastructure.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.CommandLineRunner;
import org.springframework.core.annotation.Order;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.data.mongodb.core.index.ReactiveIndexOperations;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

@Slf4j
@Component
@Order(1)
@RequiredArgsConstructor
public class DatabaseInitializer implements CommandLineRunner {

    private final ReactiveMongoTemplate mongoTemplate;
    
    private static final String DATABASE_NAME = "pdfprocessor";

    @Override
    public void run(String... args) {
        log.info("Inicializando database '{}' e collections...", DATABASE_NAME);
        
        // Inicializar collection rubricas com índice único
        initializeRubricasCollection();
        
        // Inicializar collection payroll_documents com índices
        initializePayrollDocumentsCollection();

        // payroll_entries não tinha índice: cada busca por documento varria a coleção inteira
        initializePayrollEntriesCollection();
        
        // Inicializar collection persons com índice único
        initializePersonsCollection();
        
        // Inicializar collection users com índice único em email
        initializeUsersCollection();

        // Lookup IR / SELIC / conversas — anotações @Indexed não criam índice (auto-index off)
        initializeIrTabelaTributacaoCollection();
        initializeTaxaSelicCollection();
        initializeConversationsCollection();
        initializeEstudoResumoAnoCollection();
    }

    private void initializeRubricasCollection() {
        String collectionName = "rubricas";
        log.info("Criando índices para collection '{}'...", collectionName);

        ReactiveIndexOperations indexOps = mongoTemplate.indexOps(collectionName);

        // Remover índice composto legado (codigo, tenantId) se existir — rubricas agora são globais
        indexOps.getIndexInfo()
                .filter(index -> index.getName().equals("codigo_tenantId_unique"))
                .next()
                .flatMap(oldIndex -> {
                    log.info("Removendo índice legado 'codigo_tenantId_unique' da collection '{}'...", collectionName);
                    return indexOps.dropIndex("codigo_tenantId_unique")
                            .doOnSuccess(v -> log.info("Índice legado 'codigo_tenantId_unique' removido."))
                            .onErrorResume(e -> Mono.empty());
                })
                .then(Mono.defer(() -> {
                    Index codigoIndex = new Index()
                            .on("codigo", org.springframework.data.domain.Sort.Direction.ASC)
                            .unique();
                    return indexOps.ensureIndex(codigoIndex)
                            .doOnSuccess(name -> log.info("Collection '{}' inicializada. Índice único 'codigo' criado.", collectionName))
                            .doOnError(error -> log.warn("Aviso ao criar índice na collection '{}': {}", collectionName, error.getMessage()))
                            .onErrorResume(error -> Mono.empty());
                }))
                .subscribe();
    }

    private void initializePayrollDocumentsCollection() {
        String collectionName = "payroll_documents";
        log.info("Criando índices para collection '{}'...", collectionName);
        
        ReactiveIndexOperations indexOps = mongoTemplate.indexOps(collectionName);
        
        // Remover índice antigo único em fileHash (se existir)
        indexOps.getIndexInfo()
                .filter(index -> index.getName().equals("fileHash_1"))
                .next()
                .flatMap(oldIndex -> {
                    log.info("Removendo índice antigo 'fileHash_1' da collection '{}'...", collectionName);
                    return indexOps.dropIndex("fileHash_1")
                            .doOnSuccess(v -> log.info("Índice antigo 'fileHash_1' removido com sucesso"))
                            .onErrorResume(e -> {
                                log.warn("Não foi possível remover índice antigo 'fileHash_1': {}", e.getMessage());
                                return Mono.empty();
                            });
                })
                .then(
                        // Criar novos índices
                        Mono.defer(() -> {
                            // Índice em tenantId
                            Index tenantIdIndex = new Index().on("tenantId", org.springframework.data.domain.Sort.Direction.ASC);
                            // Índice em cpf
                            Index cpfIndex = new Index().on("cpf", org.springframework.data.domain.Sort.Direction.ASC);
                            // Índice em status
                            Index statusIndex = new Index().on("status", org.springframework.data.domain.Sort.Direction.ASC);
                            // Índice em dataUpload (descendente para ordenar por mais recente)
                            Index dataUploadIndex = new Index().on("dataUpload", org.springframework.data.domain.Sort.Direction.DESC);
                            // Índice em tipo
                            Index tipoIndex = new Index().on("tipo", org.springframework.data.domain.Sort.Direction.ASC);
                            // Índice composto único em (tenantId, fileHash) - fileHash único por tenant
                            Index tenantFileHashIndex = new Index()
                                    .on("tenantId", org.springframework.data.domain.Sort.Direction.ASC)
                                    .on("fileHash", org.springframework.data.domain.Sort.Direction.ASC)
                                    .unique();
                            
                            return Mono.when(
                                    indexOps.ensureIndex(tenantIdIndex),
                                    indexOps.ensureIndex(cpfIndex),
                                    indexOps.ensureIndex(statusIndex),
                                    indexOps.ensureIndex(dataUploadIndex),
                                    indexOps.ensureIndex(tipoIndex),
                                    indexOps.ensureIndex(tenantFileHashIndex)
                            )
                            .doOnSuccess(v -> log.info("Collection '{}' inicializada com índices: tenantId, cpf, status, dataUpload, tipo, (tenantId, fileHash) único", collectionName))
                            .doOnError(error -> log.warn("Aviso ao criar índices na collection '{}': {}", collectionName, error.getMessage()))
                            .onErrorResume(error -> Mono.empty());
                        })
                )
                .switchIfEmpty(
                        // Se não havia índice antigo, criar diretamente
                        Mono.defer(() -> {
                            Index tenantIdIndex = new Index().on("tenantId", org.springframework.data.domain.Sort.Direction.ASC);
                            Index cpfIndex = new Index().on("cpf", org.springframework.data.domain.Sort.Direction.ASC);
                            Index statusIndex = new Index().on("status", org.springframework.data.domain.Sort.Direction.ASC);
                            Index dataUploadIndex = new Index().on("dataUpload", org.springframework.data.domain.Sort.Direction.DESC);
                            Index tipoIndex = new Index().on("tipo", org.springframework.data.domain.Sort.Direction.ASC);
                            Index tenantFileHashIndex = new Index()
                                    .on("tenantId", org.springframework.data.domain.Sort.Direction.ASC)
                                    .on("fileHash", org.springframework.data.domain.Sort.Direction.ASC)
                                    .unique();
                            
                            return Mono.when(
                                    indexOps.ensureIndex(tenantIdIndex),
                                    indexOps.ensureIndex(cpfIndex),
                                    indexOps.ensureIndex(statusIndex),
                                    indexOps.ensureIndex(dataUploadIndex),
                                    indexOps.ensureIndex(tipoIndex),
                                    indexOps.ensureIndex(tenantFileHashIndex)
                            )
                            .doOnSuccess(v -> log.info("Collection '{}' inicializada com índices: tenantId, cpf, status, dataUpload, tipo, (tenantId, fileHash) único", collectionName))
                            .doOnError(error -> log.warn("Aviso ao criar índices na collection '{}': {}", collectionName, error.getMessage()))
                            .onErrorResume(error -> Mono.empty());
                        })
                )
                .subscribe();
    }

    private void initializePersonsCollection() {
        String collectionName = "persons";
        log.info("Criando índices para collection '{}'...", collectionName);
        
        ReactiveIndexOperations indexOps = mongoTemplate.indexOps(collectionName);
        
        // Remover índice antigo único em cpf (se existir)
        indexOps.getIndexInfo()
                .filter(index -> index.getName().equals("cpf_1"))
                .next()
                .flatMap(oldIndex -> {
                    log.info("Removendo índice antigo 'cpf_1' da collection '{}'...", collectionName);
                    return indexOps.dropIndex("cpf_1")
                            .doOnSuccess(v -> log.info("Índice antigo 'cpf_1' removido com sucesso"))
                            .onErrorResume(e -> {
                                log.warn("Não foi possível remover índice antigo 'cpf_1': {}", e.getMessage());
                                return Mono.empty();
                            });
                })
                .then(
                        // Criar novos índices
                        Mono.defer(() -> {
                            // Índice composto único: (tenantId, cpf) - CPF único por tenant
                            Index tenantCpfIndex = new Index()
                                    .on("tenantId", org.springframework.data.domain.Sort.Direction.ASC)
                                    .on("cpf", org.springframework.data.domain.Sort.Direction.ASC)
                                    .unique();
                            
                            // Índice simples em tenantId para consultas rápidas
                            Index tenantIdIndex = new Index().on("tenantId", org.springframework.data.domain.Sort.Direction.ASC);

                            // Filtro listagem: tenant + validado (regex em nome ainda varre o subconjunto)
                            Index tenantValidadoIndex = new Index()
                                    .on("tenantId", org.springframework.data.domain.Sort.Direction.ASC)
                                    .on("validado", org.springframework.data.domain.Sort.Direction.ASC);

                            // Listagem/ordenação e filtro De–Até por atualização
                            Index tenantUpdatedAtIndex = new Index()
                                    .on("tenantId", org.springframework.data.domain.Sort.Direction.ASC)
                                    .on("updatedAt", org.springframework.data.domain.Sort.Direction.DESC);
                            
                            return Mono.when(
                                    indexOps.ensureIndex(tenantCpfIndex),
                                    indexOps.ensureIndex(tenantIdIndex),
                                    indexOps.ensureIndex(tenantValidadoIndex),
                                    indexOps.ensureIndex(tenantUpdatedAtIndex)
                            )
                            .doOnSuccess(v -> log.info(
                                    "Collection '{}' inicializada. Índices: (tenantId, cpf) único, tenantId, (tenantId, validado), (tenantId, updatedAt)",
                                    collectionName))
                            .doOnError(error -> {
                                if (error.getMessage() != null && error.getMessage().contains("duplicate")) {
                                    log.info("Índices já existem na collection '{}'", collectionName);
                                } else {
                                    log.warn("Aviso ao criar índices na collection '{}': {}", collectionName, error.getMessage());
                                }
                            })
                            .onErrorResume(error -> Mono.empty());
                        })
                )
                .switchIfEmpty(
                        // Se não havia índice antigo, criar diretamente
                        Mono.defer(() -> {
                            Index tenantCpfIndex = new Index()
                                    .on("tenantId", org.springframework.data.domain.Sort.Direction.ASC)
                                    .on("cpf", org.springframework.data.domain.Sort.Direction.ASC)
                                    .unique();
                            
                            Index tenantIdIndex = new Index().on("tenantId", org.springframework.data.domain.Sort.Direction.ASC);

                            Index tenantValidadoIndex = new Index()
                                    .on("tenantId", org.springframework.data.domain.Sort.Direction.ASC)
                                    .on("validado", org.springframework.data.domain.Sort.Direction.ASC);

                            Index tenantUpdatedAtIndex = new Index()
                                    .on("tenantId", org.springframework.data.domain.Sort.Direction.ASC)
                                    .on("updatedAt", org.springframework.data.domain.Sort.Direction.DESC);
                            
                            return Mono.when(
                                    indexOps.ensureIndex(tenantCpfIndex),
                                    indexOps.ensureIndex(tenantIdIndex),
                                    indexOps.ensureIndex(tenantValidadoIndex),
                                    indexOps.ensureIndex(tenantUpdatedAtIndex)
                            )
                            .doOnSuccess(v -> log.info(
                                    "Collection '{}' inicializada. Índices: (tenantId, cpf) único, tenantId, (tenantId, validado), (tenantId, updatedAt)",
                                    collectionName))
                            .doOnError(error -> {
                                if (error.getMessage() != null && error.getMessage().contains("duplicate")) {
                                    log.info("Índices já existem na collection '{}'", collectionName);
                                } else {
                                    log.warn("Aviso ao criar índices na collection '{}': {}", collectionName, error.getMessage());
                                }
                            })
                            .onErrorResume(error -> Mono.empty());
                        })
                )
                .subscribe();
    }

    private void initializePayrollEntriesCollection() {
        String collectionName = "payroll_entries";
        log.info("Criando índices para collection '{}'...", collectionName);

        ReactiveIndexOperations indexOps = mongoTemplate.indexOps(collectionName);
        Index documentoIdIndex = new Index().on("documentoId", org.springframework.data.domain.Sort.Direction.ASC);
        Index tenantDocumentoIndex = new Index()
                .on("tenantId", org.springframework.data.domain.Sort.Direction.ASC)
                .on("documentoId", org.springframework.data.domain.Sort.Direction.ASC);
        Index rubricaIndex = new Index().on("rubricaCodigo", org.springframework.data.domain.Sort.Direction.ASC);

        Mono.when(
                        indexOps.ensureIndex(documentoIdIndex),
                        indexOps.ensureIndex(tenantDocumentoIndex),
                        indexOps.ensureIndex(rubricaIndex))
                .doOnSuccess(v -> log.info(
                        "Collection '{}' inicializada. Índices: documentoId, (tenantId, documentoId), rubricaCodigo",
                        collectionName))
                .doOnError(error -> log.warn("Aviso ao criar índices na collection '{}': {}", collectionName, error.getMessage()))
                .onErrorResume(error -> Mono.empty())
                .subscribe();
    }

    private void initializeUsersCollection() {
        String collectionName = "users";
        log.info("Criando índices para collection '{}'...", collectionName);
        
        ReactiveIndexOperations indexOps = mongoTemplate.indexOps(collectionName);
        Index emailIndex = new Index().on("email", org.springframework.data.domain.Sort.Direction.ASC).unique();
        
        indexOps.ensureIndex(emailIndex)
                .doOnSuccess(indexName -> log.info("Collection '{}' inicializada. Índice único 'email' criado: {}", 
                        collectionName, indexName))
                .doOnError(error -> {
                    if (error.getMessage() != null && error.getMessage().contains("duplicate")) {
                        log.info("Índice 'email' já existe na collection '{}'", collectionName);
                    } else {
                        log.warn("Aviso ao criar índice na collection '{}': {}", collectionName, error.getMessage());
                    }
                })
                .onErrorResume(error -> Mono.empty())
                .subscribe();
    }

    private void initializeIrTabelaTributacaoCollection() {
        String collectionName = "ir_tabela_tributacao";
        log.info("Criando índices para collection '{}'...", collectionName);

        ReactiveIndexOperations indexOps = mongoTemplate.indexOps(collectionName);
        Index anoTipoFaixaIndex = new Index()
                .named("idx_ano_tipo_faixa")
                .on("anoCalendario", org.springframework.data.domain.Sort.Direction.ASC)
                .on("tipoIncidencia", org.springframework.data.domain.Sort.Direction.ASC)
                .on("faixa", org.springframework.data.domain.Sort.Direction.ASC)
                .unique();

        indexOps.ensureIndex(anoTipoFaixaIndex)
                .doOnSuccess(name -> log.info(
                        "Collection '{}' inicializada. Índice único 'idx_ano_tipo_faixa' criado: {}",
                        collectionName, name))
                .doOnError(error -> log.warn("Aviso ao criar índices na collection '{}': {}", collectionName, error.getMessage()))
                .onErrorResume(error -> Mono.empty())
                .subscribe();
    }

    private void initializeTaxaSelicCollection() {
        String collectionName = "taxa_selic";
        log.info("Criando índices para collection '{}'...", collectionName);

        ReactiveIndexOperations indexOps = mongoTemplate.indexOps(collectionName);
        Index reuniaoIndex = new Index()
                .on("numeroReuniaoCopom", org.springframework.data.domain.Sort.Direction.ASC)
                .unique();
        Index vigenciaIndex = new Index()
                .on("dataInicioVigencia", org.springframework.data.domain.Sort.Direction.ASC);

        Mono.when(
                        indexOps.ensureIndex(reuniaoIndex),
                        indexOps.ensureIndex(vigenciaIndex))
                .doOnSuccess(v -> log.info(
                        "Collection '{}' inicializada. Índices: numeroReuniaoCopom único, dataInicioVigencia",
                        collectionName))
                .doOnError(error -> log.warn("Aviso ao criar índices na collection '{}': {}", collectionName, error.getMessage()))
                .onErrorResume(error -> Mono.empty())
                .subscribe();
    }

    private void initializeConversationsCollection() {
        String collectionName = "conversations";
        log.info("Criando índices para collection '{}'...", collectionName);

        ReactiveIndexOperations indexOps = mongoTemplate.indexOps(collectionName);
        Index participantLastMessageIndex = new Index()
                .named("participant_last_message")
                .on("participantUserIds", org.springframework.data.domain.Sort.Direction.ASC)
                .on("lastMessageAt", org.springframework.data.domain.Sort.Direction.DESC);

        indexOps.ensureIndex(participantLastMessageIndex)
                .doOnSuccess(name -> log.info(
                        "Collection '{}' inicializada. Índice 'participant_last_message' criado: {}",
                        collectionName, name))
                .doOnError(error -> log.warn("Aviso ao criar índices na collection '{}': {}", collectionName, error.getMessage()))
                .onErrorResume(error -> Mono.empty())
                .subscribe();
    }

    private void initializeEstudoResumoAnoCollection() {
        String collectionName = "estudo_resumo_ano";
        log.info("Criando índices para collection '{}'...", collectionName);

        ReactiveIndexOperations indexOps = mongoTemplate.indexOps(collectionName);
        Index unico = new Index()
                .named("tenant_person_ano_unique")
                .on("tenantId", org.springframework.data.domain.Sort.Direction.ASC)
                .on("personId", org.springframework.data.domain.Sort.Direction.ASC)
                .on("anoCalendario", org.springframework.data.domain.Sort.Direction.ASC)
                .unique();
        Index porAno = new Index()
                .named("tenant_ano")
                .on("tenantId", org.springframework.data.domain.Sort.Direction.ASC)
                .on("anoCalendario", org.springframework.data.domain.Sort.Direction.ASC);
        Index porEmpresa = new Index()
                .named("tenant_empresa")
                .on("tenantId", org.springframework.data.domain.Sort.Direction.ASC)
                .on("empresaId", org.springframework.data.domain.Sort.Direction.ASC);
        Index porObservacao = new Index()
                .named("tenant_observacao")
                .on("tenantId", org.springframework.data.domain.Sort.Direction.ASC)
                .on("observacao", org.springframework.data.domain.Sort.Direction.ASC);
        Index porValidado = new Index()
                .named("tenant_validado")
                .on("tenantId", org.springframework.data.domain.Sort.Direction.ASC)
                .on("validado", org.springframework.data.domain.Sort.Direction.ASC);
        Index porStatus = new Index()
                .named("tenant_status")
                .on("tenantId", org.springframework.data.domain.Sort.Direction.ASC)
                .on("status", org.springframework.data.domain.Sort.Direction.ASC);

        Mono.when(
                        indexOps.ensureIndex(unico),
                        indexOps.ensureIndex(porAno),
                        indexOps.ensureIndex(porEmpresa),
                        indexOps.ensureIndex(porObservacao),
                        indexOps.ensureIndex(porValidado),
                        indexOps.ensureIndex(porStatus))
                .doOnSuccess(v -> log.info("Collection '{}' inicializada com índices do painel", collectionName))
                .doOnError(error -> log.warn("Aviso ao criar índices na collection '{}': {}", collectionName, error.getMessage()))
                .onErrorResume(error -> Mono.empty())
                .subscribe();
    }
}


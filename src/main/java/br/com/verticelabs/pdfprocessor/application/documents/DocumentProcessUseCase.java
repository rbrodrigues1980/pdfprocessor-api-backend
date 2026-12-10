package br.com.verticelabs.pdfprocessor.application.documents;

import br.com.verticelabs.pdfprocessor.application.incometax.IrpfDeclaracaoDataMapper;
import br.com.verticelabs.pdfprocessor.domain.exceptions.DeclaracaoCpfMismatchException;
import br.com.verticelabs.pdfprocessor.domain.exceptions.InvalidPdfException;
import br.com.verticelabs.pdfprocessor.domain.model.*;
import br.com.verticelabs.pdfprocessor.domain.repository.PayrollDocumentRepository;
import br.com.verticelabs.pdfprocessor.domain.repository.PayrollEntryRepository;


import br.com.verticelabs.pdfprocessor.domain.service.AiPdfExtractionService;
import br.com.verticelabs.pdfprocessor.domain.service.CrossValidationService;
import br.com.verticelabs.pdfprocessor.domain.service.ExtractionValidationService;
import br.com.verticelabs.pdfprocessor.domain.service.GridFsService;
import br.com.verticelabs.pdfprocessor.domain.service.ITextIncomeTaxService;
import br.com.verticelabs.pdfprocessor.domain.service.MonthYearDetectionService;
import br.com.verticelabs.pdfprocessor.domain.service.PdfService;
import br.com.verticelabs.pdfprocessor.infrastructure.ai.GeminiResponseParser;
import br.com.verticelabs.pdfprocessor.infrastructure.incometax.IncomeTaxGeminiHelper;
import br.com.verticelabs.pdfprocessor.infrastructure.incometax.IrpfEntregaVigenteSelector;
import br.com.verticelabs.pdfprocessor.infrastructure.pdf.*;
import br.com.verticelabs.pdfprocessor.interfaces.documents.dto.ProcessDocumentResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.time.Instant;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Slf4j
@Service
@RequiredArgsConstructor
public class DocumentProcessUseCase {

    private static final Pattern CPF_REGEX_PATTERN = Pattern.compile("(?:CPF|C\\.P\\.F\\.?):?\\s*(\\d{3}\\.\\d{3}\\.\\d{3}-\\d{2})|(\\d{11})", Pattern.CASE_INSENSITIVE);
    private static final Pattern BRUTO_REGEX_PATTERN = Pattern.compile("(?:Total\\s+de\\s+Rendimento[s]?|Rendimentos\\s+Bruto[s]?|Total\\s+Bruto|Bruto\\s+Total|Valor\\s+Bruto|\\bBruto\\b.*?)\\s*:?\\s*(\\d{1,3}(?:\\.\\d{3})*,\\d{2})", Pattern.CASE_INSENSITIVE);
    private static final Pattern DESCONTOS_REGEX_PATTERN = Pattern.compile("(?:Total\\s+de\\s+Desconto[s]?|Total\\s+Desconto[s]?|Total\\s+Descontado|Valor\\s+Descontos|Descontos\\s+Total|\\bDescontos\\b.*?)\\s*:?\\s*(\\d{1,3}(?:\\.\\d{3})*,\\d{2})", Pattern.CASE_INSENSITIVE);
    private static final Pattern LIQUIDO_REGEX_PATTERN = Pattern.compile("(?:Líquido\\s+a\\s+Receber|Valor\\s+Líquido|Líquido\\s+Recebido|Líquido\\s+Receber|Total\\s+Líquido|\\bLíquido\\b.*?)\\s*:?\\s*(\\d{1,3}(?:\\.\\d{3})*,\\d{2})", Pattern.CASE_INSENSITIVE);

    private final PayrollDocumentRepository documentRepository;
    private final PayrollEntryRepository entryRepository;
    private final GridFsService gridFsService;
    private final PdfService pdfService;
    private final AiPdfExtractionService aiPdfExtractionService;
    private final ExtractionValidationService validationService;
    private final CrossValidationService crossValidationService;

    private final MonthYearDetectionService monthYearDetectionService;
    private final ITextIncomeTaxService iTextIncomeTaxService;
    private final PdfLineParser lineParser;
    private final SabesprevFichaFinanceiraParser sabesprevFichaFinanceiraParser;
    private final PdfNormalizer normalizer;
    private final RubricaValidator rubricaValidator;
    private final IrpfDeclaracaoDataMapper irpfDeclaracaoDataMapper;
    private final InformeRendimentosFuncefExtractor informeRendimentosFuncefExtractor;
    private final DocumentUploadPreparationService documentUploadPreparationService;

    // Limite mínimo de caracteres para considerar que o PDF tem texto suficiente
    // PDFs abaixo deste limite são considerados escaneados e usarão Gemini AI
    private static final int MIN_TEXT_LENGTH_FOR_PDF = 100;

    // Proporção mínima de caracteres alfanuméricos para considerar texto legível.
    // PDFs com fontes sem mapeamento Unicode geram texto com alta proporção de símbolos.
    private static final double MIN_ALPHANUMERIC_RATIO = 0.5;

    // Palavras-chave que indicam texto legível de declaração IRPF
    private static final String[] INCOME_TAX_KEYWORDS = {
            "RESUMO", "IMPOSTO DEVIDO", "RENDIMENTOS TRIBUT", "DEDU", "DECLAR",
            "ANO-CALEND", "EXERC", "CPF", "IMPOSTO A RESTITUIR", "BASE DE C"
    };

    /** Páginas finais a tentar com Gemini quando o PDF é digitalizado (RESUMO costuma estar no fim). */
    private static final int SCANNED_IR_RESUMO_PAGE_LOOKBACK = 10;

    /** Páginas finais a varrer para PAGAMENTOS EFETUADOS em PDF digitalizado. */
    private static final int SCANNED_IR_PAGAMENTOS_PAGE_LOOKBACK = 10;

    // Palavras-chave que indicam que o texto é de um contracheque legível
    private static final String[] PAYROLL_KEYWORDS = {
            "SALARIO", "DESCONTO", "VENCIMENTO", "LIQUIDO", "BRUTO",
            "INSS", "IRRF", "FGTS", "RUBRICA", "PROVENTOS", "NOME",
            "CPF", "MATRICULA", "COMPETENCIA", "REMUNERACAO", "FERIAS",
            "GRATIFICACAO", "ADICIONAL", "CONTRIBUICAO", "PENSAO",
            "FUNCEF", "CAIXA", "PAGAMENTO", "FOLHA"
    };

    /**
     * Processa um documento PDF previamente enviado.
     * O processamento é assíncrono e não bloqueante.
     */
    public Mono<ProcessDocumentResponse> processDocument(String documentId) {
        log.info("=== INÍCIO DO PROCESSAMENTO ===");
        log.info("DocumentId: {}", documentId);

        return documentRepository.findById(documentId)
                .switchIfEmpty(Mono.error(new IllegalArgumentException("Documento não encontrado: " + documentId)))
                .flatMap(document -> {
                    // Verificar se já foi processado
                    if (document.getStatus() != DocumentStatus.PENDING) {
                        log.warn("Documento {} já foi processado. Status atual: {}", documentId, document.getStatus());
                        return Mono.error(new IllegalStateException(
                                "Documento já foi processado. Status atual: " + document.getStatus()));
                    }

                    return iniciarProcessamentoAsync(document);
                });
    }

    /**
     * Reextrai PDF já salvo no GridFS (PROCESSED ou ERROR), sem re-upload.
     * Limpa entries antigas, volta a PENDING e reusa o pipeline de processamento.
     * Ajustes manuais IRPF são preservados em {@code processIncomeTaxDocumentEntries}.
     */
    public Mono<ProcessDocumentResponse> reprocessDocument(String documentId) {
        log.info("=== INÍCIO DO REPROCESSAMENTO ===");
        log.info("DocumentId: {}", documentId);

        return documentRepository.findById(documentId)
                .switchIfEmpty(Mono.error(new IllegalArgumentException("Documento não encontrado: " + documentId)))
                .flatMap(document -> {
                    DocumentStatus status = document.getStatus();
                    if (status == DocumentStatus.PENDING || status == DocumentStatus.PROCESSING) {
                        return Mono.error(new IllegalStateException(
                                "Documento não pode ser reprocessado no status atual: " + status));
                    }
                    if (document.getOriginalFileId() == null || document.getOriginalFileId().isBlank()) {
                        return Mono.error(new IllegalStateException(
                                "Documento sem arquivo no GridFS; não é possível reprocessar sem re-upload."));
                    }

                    log.info("Reprocessando documento {} (status atual {}). Limpando entries...",
                            documentId, status);
                    document.setStatus(DocumentStatus.PENDING);
                    document.setErro(null);
                    document.setTotalEntries(null);
                    // Mantém irpfData até a reextração para preservar ajustesManuais.
                    return entryRepository.deleteByDocumentoId(documentId)
                            .then(documentRepository.save(document))
                            .flatMap(this::iniciarProcessamentoAsync);
                });
    }

    private Mono<ProcessDocumentResponse> iniciarProcessamentoAsync(PayrollDocument document) {
        String documentId = document.getId();
        document.setStatus(DocumentStatus.PROCESSING);
        return documentRepository.save(document)
                .flatMap(savedDoc -> {
                    log.info("Status atualizado para PROCESSING. Iniciando processamento...");
                    ProcessDocumentResponse immediateResponse = ProcessDocumentResponse.builder()
                            .documentId(documentId)
                            .status(DocumentStatus.PROCESSING)
                            .message("Processamento iniciado.")
                            .build();

                    processDocumentAsync(savedDoc)
                            .subscribe(
                                    result -> log.info("Processamento concluído com sucesso. Entries: {}",
                                            result),
                                    error -> {
                                        log.error("Erro no processamento assíncrono", error);
                                        documentRepository.findById(documentId)
                                                .flatMap(doc -> {
                                                    doc.setStatus(DocumentStatus.ERROR);
                                                    doc.setErro(error.getMessage());
                                                    return documentRepository.save(doc);
                                                })
                                                .subscribe();
                                    });

                    return Mono.just(immediateResponse);
                });
    }

    /**
     * Processa o documento de forma assíncrona.
     */
    private Mono<Long> processDocumentAsync(PayrollDocument document) {
        log.info("Processando documento {} (tipo: {})", document.getId(), document.getTipo());

        final long startTime = System.currentTimeMillis();
        addInfoEvent(document, null, ProcessingEventType.PROCESSING_STARTED,
                "Processamento iniciado. Tipo: " + document.getTipo().getLogLabel());

        Mono<PayrollDocument> preparedDocument = document.getTipo() == DocumentType.UNKNOWN
                ? documentUploadPreparationService.prepareUnknownDocument(document)
                        .doOnSuccess(doc -> addInfoEvent(doc, null, ProcessingEventType.TEXT_EXTRACTED,
                                "Tipo detectado: " + doc.getTipo().getLogLabel()))
                : Mono.just(document);

        return preparedDocument.flatMap(doc -> processDocumentAsyncPrepared(doc, startTime));
    }

    private Mono<Long> processDocumentAsyncPrepared(PayrollDocument document, long startTime) {
        // Documentos de declaração de IR têm informações específicas que precisam ser
        // extraídas
        if (document.getTipo() == DocumentType.INCOME_TAX) {
            log.info("Documento é declaração de IR. Extraindo informações específicas...");
            return processIncomeTaxDocument(document);
        }

        if (document.getTipo() == DocumentType.INFORME_RENDIMENTOS) {
            log.info("Documento é Informe de Rendimentos Funcef. Extraindo seção 7 / cabeçalho...");
            return processInformeRendimentosDocument(document);
        }

        return loadPdfFromGridFs(document.getOriginalFileId())
                .flatMap(pdfBytes -> {
                    log.info("PDF carregado do GridFS. Tamanho: {} bytes", pdfBytes.length);
                    return processPages(document, pdfBytes);
                })
                .flatMap(entriesCount -> {
                    long elapsed = System.currentTimeMillis() - startTime;
                    log.info("Processamento concluído. Total de entries: {}", entriesCount);

                    addInfoEvent(document, null, ProcessingEventType.PROCESSING_COMPLETED,
                            String.format("Processamento concluído. %d entries salvas em %dms.", entriesCount, elapsed),
                            Map.of("totalEntries", entriesCount, "processingTimeMs", elapsed));

                    // Atualizar documento com status PROCESSED
                    document.setStatus(DocumentStatus.PROCESSED);
                    document.setDataProcessamento(Instant.now());
                    document.setTotalEntries(entriesCount);

                    return documentRepository.save(document)
                            .thenReturn(entriesCount);
                })
                .onErrorResume(error -> {
                    long elapsed = System.currentTimeMillis() - startTime;
                    log.error("Erro ao processar documento", error);

                    addErrorEvent(document, null, ProcessingEventType.PROCESSING_FAILED,
                            "Erro no processamento: " + error.getMessage(),
                            Map.of("errorMessage", error.getMessage(), "processingTimeMs", elapsed));

                    document.setStatus(DocumentStatus.ERROR);
                    document.setErro(error.getMessage());
                    return documentRepository.save(document)
                            .then(Mono.error(error));
                });
    }

    /**
     * Carrega o PDF do GridFS.
     */
    private Mono<byte[]> loadPdfFromGridFs(String fileId) {
        return gridFsService.retrieveFile(fileId)
                .flatMap(inputStream -> {
                    try {
                        byte[] bytes = inputStream.readAllBytes();
                        inputStream.close();
                        return Mono.just(bytes);
                    } catch (Exception e) {
                        return Mono.error(new InvalidPdfException("Erro ao ler PDF do GridFS: " + e.getMessage()));
                    }
                });
    }

    /**
     * Processa todas as páginas do documento e extrai as rubricas.
     */
    private Mono<Long> processPages(PayrollDocument document, byte[] pdfBytes) {
        return pdfService.getTotalPages(new ByteArrayInputStream(pdfBytes))
                .flatMap(totalPages -> {
                    log.info("PDF possui {} páginas. Processando cada página...", totalPages);

                    addInfoEvent(document, null, ProcessingEventType.PROCESSING_STARTED,
                            String.format("PDF com %d páginas. Iniciando extração.", totalPages),
                            Map.of("totalPages", totalPages));

                    if (totalPages == 0) {
                        return Mono.just(0L);
                    }

                    // Primeiro, verificar se alguma página precisa de extração de texto de imagem
                    // Se sim, processar sequencialmente para evitar conflito de memória do
                    // Tesseract
                    return checkIfNeedsImageTextExtraction(pdfBytes, totalPages)
                            .flatMap(needsImageTextExtraction -> {
                                log.info("PDF precisa de extração de texto de imagem: {}. Processamento será {}",
                                        needsImageTextExtraction, needsImageTextExtraction ? "sequencial" : "paralelo");

                                // Se precisa de extração de texto de imagem, processar sequencialmente
                                // (concatMap)
                                // Caso contrário, processar em paralelo (flatMap)
                                Flux<PageResult> pagesFlux;
                                if (needsImageTextExtraction) {
                                    pagesFlux = Flux.range(1, totalPages)
                                            .concatMap(pageNumber -> {
                                                log.debug("Processando página {}/{} (sequencial - extração de imagem)",
                                                        pageNumber, totalPages);
                                                return processPageWithMetadata(document, pdfBytes, pageNumber,
                                                        totalPages)
                                                        .flatMap(pageResult -> saveIntermediateProgress(document)
                                                                .thenReturn(pageResult));
                                            });
                                } else {
                                    pagesFlux = Flux.range(1, totalPages)
                                            .flatMap(pageNumber -> {
                                                log.debug("Processando página {}/{} (paralelo)", pageNumber,
                                                        totalPages);
                                                return processPageWithMetadata(document, pdfBytes, pageNumber,
                                                        totalPages)
                                                        .flatMap(pageResult -> saveIntermediateProgress(document)
                                                                .thenReturn(pageResult));
                                            });
                                }

                                return pagesFlux.collectList();
                            })
                            .flatMap(pageResults -> {
                                // Pass 1: Consolidar entries de todas as páginas
                                List<PayrollEntry> allEntries = new ArrayList<>();
                                List<Integer> failedPages = new ArrayList<>();

                                log.info(
                                        "════════════════════════════════════════════════════════════════════════════════");
                                log.info("📊 PASS 1 — CONSOLIDANDO ENTRIES DE TODAS AS PÁGINAS:");
                                log.info(
                                        "════════════════════════════════════════════════════════════════════════════════");

                                for (PageResult pageResult : pageResults) {
                                    int pageNum = pageResult.getPageNumber();
                                    int pageEntriesCount = pageResult.getEntries().size();
                                    log.info("Página {} contribuiu com {} entries", pageNum, pageEntriesCount);
                                    allEntries.addAll(pageResult.getEntries());

                                    if (pageEntriesCount == 0) {
                                        failedPages.add(pageNum);
                                    }
                                }

                                log.info("📊 Pass 1: {} entries extraídas. Páginas com 0 entries: {}",
                                        allEntries.size(), failedPages);

                                // Pass 2: Multi-page retry para páginas que falharam
                                if (!failedPages.isEmpty() && aiPdfExtractionService.isEnabled()) {
                                    log.info(
                                            "════════════════════════════════════════════════════════════════════════════════");
                                    log.info("🔄 PASS 2 — MULTI-PAGE RETRY para {} páginas com 0 entries: {}",
                                            failedPages.size(), failedPages);
                                    log.info(
                                            "════════════════════════════════════════════════════════════════════════════════");

                                    return executeMultiPageRetry(document, pdfBytes, failedPages, totalPages, allEntries)
                                            .flatMap(combinedEntries -> {
                                                log.info(
                                                        "════════════════════════════════════════════════════════════════════════════════");
                                                log.info("📊 TOTAL FINAL (Pass 1 + Pass 2): {} entries", combinedEntries.size());
                                                log.info(
                                                        "════════════════════════════════════════════════════════════════════════════════");

                                                addInfoEvent(document, null, ProcessingEventType.ENTRIES_EXTRACTED,
                                                        String.format("%d rubricas extraídas de %d páginas (incluindo multi-page retry).",
                                                                combinedEntries.size(), totalPages),
                                                        Map.of("totalExtracted", combinedEntries.size(),
                                                                "totalPages", totalPages,
                                                                "failedPagesRetried", failedPages.size()));

                                                return saveIntermediateProgress(document)
                                                        .then(processEntries(document, combinedEntries));
                                            });
                                }

                                log.info(
                                        "════════════════════════════════════════════════════════════════════════════════");
                                log.info("📊 TOTAL DE ENTRIES EXTRAÍDAS DE TODAS AS PÁGINAS: {}", allEntries.size());
                                log.info(
                                        "════════════════════════════════════════════════════════════════════════════════");

                                addInfoEvent(document, null, ProcessingEventType.ENTRIES_EXTRACTED,
                                        String.format("%d rubricas extraídas de %d páginas.", allEntries.size(), totalPages),
                                        Map.of("totalExtracted", allEntries.size(), "totalPages", totalPages));

                                return saveIntermediateProgress(document)
                                        .then(processEntries(document, allEntries));
                            });
                });
    }

    /**
     * Processa as entries extraídas (validação e persistência).
     */
    private Mono<Long> processEntries(PayrollDocument document, List<PayrollEntry> allEntries) {
        if (allEntries.isEmpty()) {
            log.warn("Nenhuma rubrica foi extraída do documento");
            addWarnEvent(document, null, ProcessingEventType.ENTRIES_EXTRACTED,
                    "Nenhuma rubrica foi extraída do documento.", Map.of("totalExtracted", 0));
            return Mono.just(0L);
        }

        log.info("=== VALIDAÇÃO DE RUBRICAS ===");
        log.info("Total de entries extraídas: {}", allEntries.size());

        // Mostrar códigos das rubricas extraídas
        if (!allEntries.isEmpty()) {
            String codigos = allEntries.stream()
                    .map(PayrollEntry::getRubricaCodigo)
                    .distinct()
                    .collect(java.util.stream.Collectors.joining(", "));
            log.info("Códigos de rubricas extraídas: {}", codigos);
        }

        // Validar cada entry antes de salvar, rastreando rubricas não encontradas
        List<String> rubricasNotFound = java.util.Collections.synchronizedList(new ArrayList<>());

        return Flux.fromIterable(allEntries)
                .flatMap(entry -> validateEntry(entry)
                        .switchIfEmpty(Mono.defer(() -> {
                            rubricasNotFound.add(entry.getRubricaCodigo() +
                                    (entry.getRubricaDescricao() != null ? " - " + entry.getRubricaDescricao() : ""));
                            return Mono.empty();
                        })))
                .collectList()
                .flatMap(validEntries -> {
                    int ignoredCount = allEntries.size() - validEntries.size();

                    log.info("=== RESULTADO DA VALIDAÇÃO ===");
                    log.info("Entries extraídas: {}", allEntries.size());
                    log.info("Entries válidas (rubrica encontrada no banco): {}", validEntries.size());
                    log.info("Entries ignoradas (rubrica não encontrada): {}", ignoredCount);

                    // Emitir eventos de rubricas não encontradas (agrupadas por código único)
                    if (!rubricasNotFound.isEmpty()) {
                        // Agrupar por código para não ter eventos duplicados
                        Map<String, Long> rubricaCounts = rubricasNotFound.stream()
                                .collect(java.util.stream.Collectors.groupingBy(r -> r, java.util.stream.Collectors.counting()));

                        for (Map.Entry<String, Long> rubricaEntry : rubricaCounts.entrySet()) {
                            addWarnEvent(document, null, ProcessingEventType.RUBRICA_NOT_FOUND,
                                    String.format("Rubrica não cadastrada: %s (%dx)",
                                            rubricaEntry.getKey(), rubricaEntry.getValue()),
                                    Map.of("rubrica", rubricaEntry.getKey(), "occurrences", rubricaEntry.getValue()));
                        }
                    }

                    if (validEntries.isEmpty()) {
                        log.warn("⚠️ Nenhuma entry válida após validação de rubricas. " +
                                "Verifique se as rubricas estão cadastradas na API 1 (Rubricas).");
                        addWarnEvent(document, null, ProcessingEventType.ENTRIES_SAVED,
                                String.format("Nenhuma entry salva. %d extraídas, %d ignoradas (rubricas não cadastradas).",
                                        allEntries.size(), ignoredCount),
                                Map.of("totalExtracted", allEntries.size(), "totalValid", 0,
                                        "totalIgnored", ignoredCount));
                        return Mono.just(0L);
                    }

                    // Mostrar códigos das rubricas válidas
                    String codigosValidos = validEntries.stream()
                            .map(PayrollEntry::getRubricaCodigo)
                            .distinct()
                            .collect(java.util.stream.Collectors.joining(", "));
                    log.info("Códigos de rubricas válidas: {}", codigosValidos);

                    log.info("════════════════════════════════════════════════════════════════════════════════");
                    log.info("💾 SALVANDO {} ENTRIES VÁLIDAS NO BANCO DE DADOS:", validEntries.size());
                    log.info("════════════════════════════════════════════════════════════════════════════════");

                    // Mostrar todas as entries que serão salvas
                    for (int idx = 0; idx < validEntries.size(); idx++) {
                        PayrollEntry entry = validEntries.get(idx);
                        log.info(
                                "Entry[{}]: código=[{}], descrição=[{}], valor=[{}], referência=[{}], origem=[{}], página=[{}]",
                                idx + 1, entry.getRubricaCodigo(), entry.getRubricaDescricao(), entry.getValor(),
                                entry.getReferencia(), entry.getOrigem(), entry.getPagina());
                    }

                    log.info("════════════════════════════════════════════════════════════════════════════════");

                    final int totalExtracted = allEntries.size();
                    final int totalIgnored = ignoredCount;

                    return entryRepository.saveAll(Flux.fromIterable(validEntries))
                            .count()
                            .doOnNext(count -> {
                                log.info(
                                        "════════════════════════════════════════════════════════════════════════════════");
                                log.info("✅ {} ENTRIES SALVAS COM SUCESSO NO MONGODB", count);
                                log.info(
                                        "════════════════════════════════════════════════════════════════════════════════");

                                addInfoEvent(document, null, ProcessingEventType.ENTRIES_SAVED,
                                        String.format("%d entries salvas. %d extraídas, %d ignoradas (rubricas não cadastradas).",
                                                count, totalExtracted, totalIgnored),
                                        Map.of("totalSaved", count, "totalExtracted", totalExtracted,
                                                "totalIgnored", totalIgnored));
                            });
                });
    }

    /**
     * Resultado do processamento de uma página (entries + número real da página).
     * O pageNumber é obrigatório para retry após flatMap paralelo (ordem da lista ≠ ordem das páginas).
     */
    static class PageResult {
        final List<PayrollEntry> entries;
        final int pageNumber;

        PageResult(List<PayrollEntry> entries, int pageNumber) {
            this.entries = entries != null ? entries : new ArrayList<>();
            this.pageNumber = pageNumber;
        }

        List<PayrollEntry> getEntries() {
            return entries;
        }

        int getPageNumber() {
            return pageNumber;
        }
    }

    /**
     * Pass 2: Multi-page retry para páginas que não extraíram nenhuma rubrica.
     * Para cada página que falhou, tenta:
     * 1. Extração com prompt para página parcial (CONTRACHEQUE_EXTRACTION_PARTIAL)
     * 2. Se ainda falhar, extração multi-page com página anterior + falha (duas imagens)
     *
     * As entries do retry são adicionadas ao resultado do Pass 1, com deduplicação.
     */
    private Mono<List<PayrollEntry>> executeMultiPageRetry(PayrollDocument document, byte[] pdfBytes,
                                                            List<Integer> failedPages, int totalPages,
                                                            List<PayrollEntry> pass1Entries) {

        return Flux.fromIterable(failedPages)
                .concatMap(failedPage -> {
                    log.info("🔄 Multi-page retry para página {}...", failedPage);

                    addInfoEvent(document, failedPage, ProcessingEventType.MULTIPAGE_RETRY_STARTED,
                            String.format("Retry multi-page iniciado para página %d.", failedPage));

                    String origem = determinePageOrigin(document, failedPage);
                    long retryStart = System.currentTimeMillis();

                    // Estratégia 1: Tentar extração com prompt para página parcial
                    return aiPdfExtractionService.extractPayrollDataPartialPage(pdfBytes, failedPage)
                            .flatMap(jsonResponse -> {
                                if (jsonResponse == null || jsonResponse.trim().isEmpty()) {
                                    return Mono.just(new ArrayList<PayrollEntry>());
                                }

                                GeminiResponseParser.ParsedPayrollData parsedData =
                                        GeminiResponseParser.parsePayrollResponse(
                                                jsonResponse, document.getId(),
                                                document.getTenantId(), origem, failedPage);

                                if (parsedData != null && !parsedData.getEntries().isEmpty()) {
                                    long elapsed = System.currentTimeMillis() - retryStart;
                                    log.info("✅ Página parcial {}: {} rubricas extraídas em {}ms",
                                            failedPage, parsedData.getEntries().size(), elapsed);
                                    addInfoEvent(document, failedPage, ProcessingEventType.MULTIPAGE_RETRY_COMPLETED,
                                            String.format("Extração parcial OK: %d rubricas em %dms.",
                                                    parsedData.getEntries().size(), elapsed),
                                            Map.of("rubricasCount", parsedData.getEntries().size(),
                                                    "processingTimeMs", elapsed, "strategy", "partial_page"));
                                    return Mono.just(parsedData.getEntries());
                                }

                                // Estratégia 2: Multi-page com página anterior + página que falhou
                                return tryMultiPageWithAdjacentPages(document, pdfBytes, failedPage,
                                        totalPages, origem, retryStart);
                            })
                            .onErrorResume(error -> {
                                log.warn("⚠️ Retry parcial falhou para página {}: {}. Tentando multi-page...",
                                        failedPage, error.getMessage());
                                long retryStart2 = System.currentTimeMillis();
                                return tryMultiPageWithAdjacentPages(document, pdfBytes, failedPage,
                                        totalPages, origem, retryStart2);
                            });
                })
                .collectList()
                .map(retryResultsList -> {
                    // Combinar Pass 1 + todos os resultados do Pass 2
                    List<PayrollEntry> combinedEntries = new ArrayList<>(pass1Entries);
                    int pass2Count = 0;

                    for (List<PayrollEntry> retryEntries : retryResultsList) {
                        combinedEntries.addAll(retryEntries);
                        pass2Count += retryEntries.size();
                    }

                    log.info("📊 Pass 2 adicionou {} entries. Total combinado: {} (Pass 1: {} + Pass 2: {})",
                            pass2Count, combinedEntries.size(), pass1Entries.size(), pass2Count);

                    // Deduplicar entries
                    List<PayrollEntry> deduplicatedEntries = deduplicateEntries(combinedEntries);
                    if (deduplicatedEntries.size() < combinedEntries.size()) {
                        log.info("🔄 Deduplicação removeu {} entries duplicadas. Final: {}",
                                combinedEntries.size() - deduplicatedEntries.size(), deduplicatedEntries.size());
                    }

                    return deduplicatedEntries;
                });
    }

    /**
     * Tenta extração multi-page combinando a página que falhou com suas adjacentes.
     * Tenta primeiro com a página anterior (N-1 + N), depois com a próxima (N + N+1).
     */
    private Mono<List<PayrollEntry>> tryMultiPageWithAdjacentPages(PayrollDocument document, byte[] pdfBytes,
                                                                    int failedPage, int totalPages,
                                                                    String origem, long retryStart) {
        // Tentar com página anterior primeiro (mais provável — a continuação vem da anterior)
        if (failedPage > 1) {
            List<Integer> pages = List.of(failedPage - 1, failedPage);
            log.info("🔄 Tentando multi-page com páginas {} para recuperar dados da página {}...",
                    pages, failedPage);

            return aiPdfExtractionService.extractPayrollDataMultiPage(pdfBytes, pages)
                    .flatMap(jsonResponse -> parseMultiPageResponse(document, jsonResponse,
                            failedPage, pages, origem, retryStart))
                    .onErrorResume(error -> {
                        log.warn("⚠️ Multi-page com páginas {}-{} falhou: {}",
                                failedPage - 1, failedPage, error.getMessage());

                        // Tentar com a próxima página
                        if (failedPage < totalPages) {
                            return tryMultiPageWithNextPage(document, pdfBytes, failedPage,
                                    totalPages, origem, retryStart);
                        }

                        long elapsed = System.currentTimeMillis() - retryStart;
                        addWarnEvent(document, failedPage, ProcessingEventType.MULTIPAGE_RETRY_FAILED,
                                String.format("Multi-page retry falhou para página %d após %dms.", failedPage, elapsed),
                                Map.of("processingTimeMs", elapsed));
                        return Mono.just(new ArrayList<>());
                    });
        } else if (failedPage < totalPages) {
            return tryMultiPageWithNextPage(document, pdfBytes, failedPage,
                    totalPages, origem, retryStart);
        }

        long elapsed = System.currentTimeMillis() - retryStart;
        addWarnEvent(document, failedPage, ProcessingEventType.MULTIPAGE_RETRY_FAILED,
                String.format("Multi-page retry não aplicável para página %d (sem adjacentes).", failedPage),
                Map.of("processingTimeMs", elapsed));
        return Mono.just(new ArrayList<>());
    }

    /**
     * Tenta multi-page com a próxima página (failedPage + failedPage+1).
     */
    private Mono<List<PayrollEntry>> tryMultiPageWithNextPage(PayrollDocument document, byte[] pdfBytes,
                                                               int failedPage, int totalPages,
                                                               String origem, long retryStart) {
        if (failedPage >= totalPages) {
            return Mono.just(new ArrayList<>());
        }

        List<Integer> pages = List.of(failedPage, failedPage + 1);
        log.info("🔄 Tentando multi-page com páginas {} para recuperar dados da página {}...",
                pages, failedPage);

        return aiPdfExtractionService.extractPayrollDataMultiPage(pdfBytes, pages)
                .flatMap(jsonResponse -> parseMultiPageResponse(document, jsonResponse,
                        failedPage, pages, origem, retryStart))
                .onErrorResume(error -> {
                    long elapsed = System.currentTimeMillis() - retryStart;
                    log.warn("⚠️ Multi-page com páginas {}-{} também falhou: {}",
                            failedPage, failedPage + 1, error.getMessage());
                    addWarnEvent(document, failedPage, ProcessingEventType.MULTIPAGE_RETRY_FAILED,
                            String.format("Multi-page retry falhou para página %d após %dms: %s",
                                    failedPage, elapsed, error.getMessage()),
                            Map.of("processingTimeMs", elapsed, "errorMessage", error.getMessage()));
                    return Mono.just(new ArrayList<>());
                });
    }

    /**
     * Parseia resposta do multi-page extraction.
     * A resposta pode ser um JSON array (múltiplos contracheques) ou um JSON object (único).
     */
    private Mono<List<PayrollEntry>> parseMultiPageResponse(PayrollDocument document, String jsonResponse,
                                                             int failedPage, List<Integer> pages,
                                                             String origem, long retryStart) {
        long elapsed = System.currentTimeMillis() - retryStart;

        if (jsonResponse == null || jsonResponse.trim().isEmpty()) {
            log.warn("⚠️ Multi-page retornou vazio para páginas {}", pages);
            addWarnEvent(document, failedPage, ProcessingEventType.MULTIPAGE_RETRY_FAILED,
                    String.format("Multi-page retornou vazio para páginas %s (%dms).", pages, elapsed),
                    Map.of("processingTimeMs", elapsed, "pages", pages.toString()));
            return Mono.just(new ArrayList<>());
        }

        log.info("✅ Multi-page retornou {} chars de JSON para páginas {}", jsonResponse.length(), pages);

        List<PayrollEntry> multiPageEntries = new ArrayList<>();
        String trimmedJson = jsonResponse.trim();

        try {
            if (trimmedJson.startsWith("[")) {
                // Array de contracheques — parsear cada um
                com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
                com.fasterxml.jackson.databind.JsonNode arrayNode = mapper.readTree(trimmedJson);

                if (arrayNode.isArray()) {
                    for (com.fasterxml.jackson.databind.JsonNode itemNode : arrayNode) {
                        String itemJson = mapper.writeValueAsString(itemNode);
                        GeminiResponseParser.ParsedPayrollData parsedData =
                                GeminiResponseParser.parsePayrollResponse(
                                        itemJson, document.getId(),
                                        document.getTenantId(), origem, failedPage);
                        if (parsedData != null && !parsedData.getEntries().isEmpty()) {
                            multiPageEntries.addAll(parsedData.getEntries());
                        }
                    }
                }
            } else {
                // Objeto único — parsear normalmente
                GeminiResponseParser.ParsedPayrollData parsedData =
                        GeminiResponseParser.parsePayrollResponse(
                                trimmedJson, document.getId(),
                                document.getTenantId(), origem, failedPage);
                if (parsedData != null && !parsedData.getEntries().isEmpty()) {
                    multiPageEntries.addAll(parsedData.getEntries());
                }
            }
        } catch (Exception e) {
            log.error("❌ Erro ao parsear resposta multi-page para páginas {}: {}", pages, e.getMessage());
        }

        if (!multiPageEntries.isEmpty()) {
            log.info("📊 Multi-page páginas {}: {} rubricas recuperadas em {}ms",
                    pages, multiPageEntries.size(), elapsed);
            addInfoEvent(document, failedPage, ProcessingEventType.MULTIPAGE_RETRY_COMPLETED,
                    String.format("Multi-page recovery OK: %d rubricas de páginas %s em %dms.",
                            multiPageEntries.size(), pages, elapsed),
                    Map.of("rubricasCount", multiPageEntries.size(), "processingTimeMs", elapsed,
                            "pages", pages.toString(), "strategy", "multi_page"));
        } else {
            log.warn("⚠️ Multi-page não recuperou rubricas de páginas {}", pages);
            addWarnEvent(document, failedPage, ProcessingEventType.MULTIPAGE_RETRY_FAILED,
                    String.format("Multi-page não recuperou rubricas de páginas %s (%dms).", pages, elapsed),
                    Map.of("processingTimeMs", elapsed, "pages", pages.toString()));
        }

        return Mono.just(multiPageEntries);
    }

    /**
     * Deduplica entries por chave composta (rubricaCodigo + referencia + valor).
     * Se houver duplicatas, mantém a que veio de página mais alta (provável multi-page retry,
     * que tende a ter contexto mais completo).
     */
    private List<PayrollEntry> deduplicateEntries(List<PayrollEntry> entries) {
        Map<String, PayrollEntry> uniqueEntries = new java.util.LinkedHashMap<>();

        for (PayrollEntry entry : entries) {
            String key = entry.getRubricaCodigo() + "|" +
                    (entry.getReferencia() != null ? entry.getReferencia() : "null") + "|" +
                    (entry.getValor() != null ? entry.getValor().toPlainString() : "null");

            if (uniqueEntries.containsKey(key)) {
                // Se duplicata, manter a de página mais alta (provavelmente do multi-page retry)
                PayrollEntry existing = uniqueEntries.get(key);
                if (entry.getPagina() > existing.getPagina()) {
                    uniqueEntries.put(key, entry);
                }
            } else {
                uniqueEntries.put(key, entry);
            }
        }

        return new ArrayList<>(uniqueEntries.values());
    }

    /**
     * Processa uma página específica e retorna as entries extraídas + metadados.
     * Para páginas com texto ilegível (escaneadas ou com fontes sem mapeamento Unicode),
     * usa extração JSON estruturada do Gemini Vision (Fase 2).
     * Para páginas digitais com texto legível, usa o parser regex tradicional.
     */
        Mono<PageResult> processPageWithMetadata(PayrollDocument document, byte[] pdfBytes,
            int pageNumber, int totalPages) {
        // Tentar extrair texto normalmente primeiro
        return pdfService.extractTextFromPage(new ByteArrayInputStream(pdfBytes), pageNumber)
                .flatMap(pageText -> {
                    // Continuação Funcef portal só com totais: 0 rubricas é esperado — não chama Gemini
                    if (shouldSkipGeminiForFuncefPortalTotalsOnly(document, pageText)) {
                        int textLen = pageText != null ? pageText.trim().length() : 0;
                        log.info(
                                "Página {}: continuação Funcef portal sem rubricas (só totais/rodapé) — pulando Gemini ({} chars)",
                                pageNumber, textLen);
                        addInfoEvent(document, pageNumber, ProcessingEventType.TEXT_EXTRACTED,
                                String.format(
                                        "Página %d é continuação Funcef (Página 2 de N) sem rubricas — Gemini não necessário.",
                                        pageNumber),
                                Map.of("textLength", textLen, "skippedGemini", true));
                        return Mono.just(new PageResult(new ArrayList<>(), pageNumber));
                    }

                    // Se o texto extraído for ilegível (muito curto OU com fontes sem Unicode mapping),
                    // tentar usar Gemini AI com JSON estruturado
                    if (!isTextReadable(pageText)) {
                        int textLen = pageText != null ? pageText.trim().length() : 0;
                        log.info(
                                "\uD83D\uDD0D Texto extraído insuficiente ou ilegível ({} caracteres) na página {}. Tentando Gemini AI (JSON estruturado)...",
                                textLen, pageNumber);

                        addWarnEvent(document, pageNumber, ProcessingEventType.TEXT_UNREADABLE,
                                String.format("Texto ilegível (%d chars). Fontes sem mapeamento Unicode ou PDF escaneado.", textLen),
                                Map.of("textLength", textLen));

                        return saveIntermediateProgress(document)
                                .then(processPageWithGemini(document, pdfBytes, pageNumber));
                    }

                    // Texto legível — parser regex
                    int readableLen = pageText != null ? pageText.trim().length() : 0;
                    addInfoEvent(document, pageNumber, ProcessingEventType.TEXT_EXTRACTED,
                            String.format("Texto legível extraído (%d chars). Usando parser regex.", readableLen),
                            Map.of("textLength", readableLen));

                    return processPageTextWithParser(document, pageText, pageNumber)
                            .flatMap(parserResult -> {
                                // Se o parser regex não encontrou nenhuma rubrica, acionar fallback
                                if (parserResult.getEntries().isEmpty()) {
                                    if (!DocumentTypeDetectionServiceImpl.looksLikePayslipPage(pageText)) {
                                        log.info("Página {}: texto legível sem marcadores de contracheque — pulando Gemini", pageNumber);
                                        addInfoEvent(document, pageNumber, ProcessingEventType.TEXT_EXTRACTED,
                                                String.format("Página %d não parece contracheque (sem rubricas nem cabeçalho conhecido) — Gemini não necessário.", pageNumber),
                                                Map.of("entriesCount", 0, "skippedGemini", true));
                                        return Mono.just(parserResult);
                                    }
                                    if (aiPdfExtractionService.isEnabled()) {
                                        log.warn("\u26A0\uFE0F Parser regex extraiu 0 rubricas na página {}. Acionando fallback para Gemini AI...", pageNumber);
                                        addWarnEvent(document, pageNumber, ProcessingEventType.TEXT_UNREADABLE,
                                                String.format("Parser regex extraiu 0 rubricas na página %d. Iniciando extração via Gemini AI...", pageNumber),
                                                Map.of("entriesCount", 0));
                                        return saveIntermediateProgress(document)
                                                .then(processPageWithGemini(document, pdfBytes, pageNumber));
                                    } else {
                                        log.warn("\u26A0\uFE0F Parser regex extraiu 0 rubricas na página {}, mas Gemini AI está desabilitado.", pageNumber);
                                        return Mono.just(parserResult);
                                    }
                                }

                                // Tentar extrair CPF e totais do texto para realizar a validação
                                BigDecimal bruto = extractDecimal(pageText, BRUTO_REGEX_PATTERN);
                                BigDecimal descontos = extractDecimal(pageText, DESCONTOS_REGEX_PATTERN);
                                BigDecimal liquido = extractDecimal(pageText, LIQUIDO_REGEX_PATTERN);
                                String cpf = extractString(pageText, CPF_REGEX_PATTERN);

                                boolean canValidate = bruto != null && descontos != null && liquido != null;
                                if (!canValidate) {
                                    log.info("\u2139\uFE0F Totais não extraídos por regex na página {}. Aceitando extração por regex sem validação aritmética.", pageNumber);
                                    addInfoEvent(document, pageNumber, ProcessingEventType.VALIDATION_PASSED,
                                            String.format("Extração via regex na página %d concluída. Totais não encontrados no texto para validação aritmética.", pageNumber),
                                            Map.of("rubricasCount", parserResult.getEntries().size()));
                                    return Mono.just(parserResult);
                                }

                                ValidationResult validation = validationService.validatePayrollExtraction(
                                        parserResult.getEntries(),
                                        bruto,
                                        descontos,
                                        liquido,
                                        cpf,
                                        null
                                );

                                double score = validation.confidenceScore();
                                String scoreStr = String.format("%.2f", score);

                                log.info("\uD83D\uDCCA Página {} (Parser Regex) - {} rubricas extraídas, score={}, recommendation={}",
                                        pageNumber, parserResult.getEntries().size(),
                                        scoreStr, validation.recommendation());

                                if (!validation.isValid()) {
                                    List<String> issueMessages = new ArrayList<>();
                                    List<Map<String, Object>> issueDetails = new ArrayList<>();
                                    for (ValidationIssue issue : validation.issues()) {
                                        log.warn("  \u26A0\uFE0F Validação: [{}] {} \u2014 esperado={}, encontrado={}",
                                                issue.type(), issue.message(),
                                                issue.expected(), issue.found());
                                        issueMessages.add(issue.type() + ": " + issue.message());
                                        Map<String, Object> issueMap = new HashMap<>();
                                        issueMap.put("type", issue.type());
                                        issueMap.put("message", issue.message());
                                        if (issue.expected() != null) issueMap.put("expected", issue.expected());
                                        if (issue.found() != null) issueMap.put("found", issue.found());
                                        issueDetails.add(issueMap);
                                    }

                                    Map<String, Object> valDetails = new HashMap<>();
                                    valDetails.put("score", score);
                                    valDetails.put("recommendation", validation.recommendation());
                                    valDetails.put("issues", issueDetails);
                                    valDetails.put("rubricasCount", parserResult.getEntries().size());
                                    valDetails.put("salarioBruto", bruto);
                                    valDetails.put("totalDescontos", descontos);
                                    valDetails.put("salarioLiquido", liquido);

                                    if (aiPdfExtractionService.isEnabled()) {
                                        log.warn("\u26A0\uFE0F Validação reprovada para parser regex na página {} (score: {}). Iniciando fallback para Gemini AI...", pageNumber, scoreStr);
                                        addWarnEvent(document, pageNumber, ProcessingEventType.VALIDATION_FAILED,
                                                String.format("Validação da extração por regex reprovada na página %d (score: %s). Acionando fallback para Gemini AI...", pageNumber, scoreStr),
                                                valDetails);
                                        return saveIntermediateProgress(document)
                                                .then(processPageWithGeminiKeepingRegexFallback(
                                                        document, pdfBytes, pageNumber, parserResult, score,
                                                        bruto, descontos, liquido, cpf));
                                    } else {
                                        log.warn("\u26A0\uFE0F Validação reprovada para parser regex na página {} (score: {}), mas Gemini AI está desabilitado.", pageNumber, scoreStr);
                                        addWarnEvent(document, pageNumber, ProcessingEventType.VALIDATION_FAILED,
                                                String.format("Validação da extração por regex reprovada na página %d (score: %s), mas Gemini AI está desabilitado. Mantendo extração por regex.", pageNumber, scoreStr),
                                                valDetails);
                                        return Mono.just(parserResult);
                                    }
                                }

                                addInfoEvent(document, pageNumber, ProcessingEventType.VALIDATION_PASSED,
                                        String.format("Extração via regex validada com sucesso na página %d (score: %s).", pageNumber, scoreStr),
                                        Map.of("score", score, "recommendation", validation.recommendation(),
                                                "rubricasCount", parserResult.getEntries().size()));

                                return Mono.just(parserResult);
                            });
                })
                .onErrorResume(error -> {
                    log.error("Erro ao processar página {}", pageNumber, error);
                    // Continuar processamento mesmo com erro em uma página
                    return Mono.just(new PageResult(new ArrayList<>(), pageNumber));
                });
    }

    /**
     * Processa texto extraído usando o parser regex tradicional.
     * Usado para PDFs digitais ou como fallback quando o Gemini JSON falha.
     */
    private Mono<PageResult> processPageTextWithParser(PayrollDocument document, String pageText, int pageNumber) {
        // Se texto vazio, retornar resultado vazio
        if (pageText == null || pageText.isEmpty()) {
            return Mono.just(new PageResult(new ArrayList<>(), pageNumber));
        }

        // Determinar origem da página
        String origemDetectada = determinePageOrigin(document, pageNumber);
        // Continuação Funcef portal pode ter sido classificada como CAIXA no upload antigo
        final String origem;
        if (document.getTipo() == DocumentType.SABESP) {
            origem = "SABESP";
        } else if (document.getTipo() == DocumentType.SABESPREV_FICHA) {
            origem = "SABESPREV";
        } else if (document.getTipo() == DocumentType.FUNCEF
                && !"FUNCEF".equals(origemDetectada)
                && !"FUNCEF_DEMONSTRATIVO".equals(origemDetectada)
                && DocumentTypeDetectionServiceImpl.looksLikeFuncefPortalContinuation(pageText)) {
            origem = "FUNCEF";
            log.info("Página {}: origem forçada para FUNCEF (continuação portal)", pageNumber);
        } else {
            origem = origemDetectada;
        }
        log.debug("Página {} - Origem: {}", pageNumber, origem);

        // Determinar tipo do documento para esta página
        DocumentType pageType = determinePageType(document, origem);

        // Extrair referência (mês/ano) da página
        return monthYearDetectionService.detectMonthYear(pageText)
                .map(monthYearOpt -> {
                    String referencia = monthYearOpt.orElse(null);
                    if (referencia == null) {
                        log.warn("Não foi possível detectar referência na página {}", pageNumber);
                        // Evita mesesDetectados.get(0) em PDF multi-ano Funcef (pegaria o mês errado).
                        if (pageType != DocumentType.FUNCEF && !document.getMesesDetectados().isEmpty()) {
                            referencia = document.getMesesDetectados().get(0);
                        }
                    }

                    log.info("════════════════════════════════════════════════════════════════════════════════");
                    log.info("🔍 EXTRAINDO RUBRICAS DA PÁGINA {} (tipo: {}, referência: {}) — Parser Regex",
                            pageNumber, pageType, referencia);
                    log.info("════════════════════════════════════════════════════════════════════════════════");

                    List<PdfLineParser.ParsedLine> parsedLines;
                    if (pageType == DocumentType.SABESPREV_FICHA
                            || document.getTipo() == DocumentType.SABESPREV_FICHA) {
                        String ano = document.getAnoDetectado() != null
                                ? String.valueOf(document.getAnoDetectado())
                                : SabesprevFichaMetadataExtractor.extract(pageText)
                                        .map(SabesprevFichaMetadataExtractor.SabesprevFichaMetadata::ano)
                                        .orElse(null);
                        parsedLines = sabesprevFichaFinanceiraParser.parse(pageText, ano);
                    } else if (pageType == DocumentType.FUNCEF) {
                        parsedLines = lineParser.parseLinesFuncef(pageText, referencia);
                    } else {
                        parsedLines = lineParser.parseLines(pageText, pageType);
                    }

                    // Continuação Funcef portal: se cabeçalho não trouxe mês, usa competência
                    // da primeira linha com mês calendário 01-12 (não 13/abono).
                    if (referencia == null && pageType == DocumentType.FUNCEF && !parsedLines.isEmpty()) {
                        String fromLine = firstCalendarMesPagamento(parsedLines);
                        if (fromLine != null) {
                            referencia = fromLine;
                            log.info("Página {}: mesPagamento derivado da linha Funcef → {}", pageNumber, referencia);
                        }
                    }

                    log.info("📊 Total de linhas parseadas: {}", parsedLines.size());

                    List<PayrollEntry> entries = new ArrayList<>();
                    for (int idx = 0; idx < parsedLines.size(); idx++) {
                        PdfLineParser.ParsedLine parsedLine = parsedLines.get(idx);
                        log.debug("Processando linha [{}]: código=[{}], valor=[{}]",
                                idx + 1, parsedLine.getCodigo(), parsedLine.getValorStr());

                        String finalReferencia = parsedLine.getReferencia() != null
                                ? parsedLine.getReferencia()
                                : referencia;

                        // Ficha anual: cada linha já traz YYYY-MM — usar também como mesPagamento
                        String mesPagamentoEntry = (document.getTipo() == DocumentType.SABESPREV_FICHA
                                || pageType == DocumentType.SABESPREV_FICHA)
                                ? finalReferencia
                                : referencia;

                        PayrollEntry entry = createEntryFromParsedLine(
                                document.getId(),
                                document.getTenantId(),
                                parsedLine,
                                finalReferencia,
                                origem,
                                pageNumber,
                                mesPagamentoEntry);

                        if (entry != null) {
                            entries.add(entry);
                        }
                    }

                    log.info("📊 Página {} - {} rubricas extraídas (parser), {} entries criadas",
                            pageNumber, parsedLines.size(), entries.size());

                    return new PageResult(entries, pageNumber);
                });
    }

    /**
     * Funcef portal: páginas {@code 2 de N} só com totais/rodapé não devem acionar Gemini.
     */
    private boolean shouldSkipGeminiForFuncefPortalTotalsOnly(PayrollDocument document, String pageText) {
        if (document == null || document.getTipo() != DocumentType.FUNCEF) {
            return false;
        }
        return DocumentTypeDetectionServiceImpl.isFuncefPortalTotalsOnlyContinuation(pageText);
    }

    /**
     * Primeira competência de linha com mês 01–12, normalizada para {@code YYYY-MM}.
     */
    private String firstCalendarMesPagamento(List<PdfLineParser.ParsedLine> parsedLines) {
        for (PdfLineParser.ParsedLine line : parsedLines) {
            String ref = line.getReferencia();
            if (ref == null || ref.isBlank()) {
                continue;
            }
            String normalized = normalizer.normalizeReference(ref);
            if (normalized != null && normalized.matches("\\d{4}-\\d{2}")) {
                int month = Integer.parseInt(normalized.substring(5, 7));
                if (month >= 1 && month <= 12) {
                    return normalized;
                }
            }
        }
        return null;
    }

    /**
     * Determina a origem de uma página baseado nos detectedPages do documento.
     */
    private String determinePageOrigin(PayrollDocument document, int pageNumber) {
        return document.getDetectedPages().stream()
                .filter(dp -> dp.getPage().equals(pageNumber))
                .map(DetectedPage::getOrigem)
                .findFirst()
                .orElse(document.getTipo().name()); // Fallback para o tipo do documento
    }

    /**
     * Determina o tipo do documento para uma página específica.
     */
    private DocumentType determinePageType(PayrollDocument document, String origem) {
        if ("CAIXA".equals(origem)) {
            return DocumentType.CAIXA;
        } else if ("FUNCEF".equals(origem)) {
            return DocumentType.FUNCEF;
        } else if ("FUNCEF_DEMONSTRATIVO".equals(origem)) {
            return DocumentType.FUNCEF_DEMONSTRATIVO;
        } else if ("SABESP".equals(origem)) {
            return DocumentType.SABESP;
        } else if ("SABESPREV".equals(origem) || "SABESPREV_FICHA".equals(origem)) {
            return DocumentType.SABESPREV_FICHA;
        } else {
            return document.getTipo();
        }
    }

    /**
     * Cria uma PayrollEntry a partir de uma linha parseada, validando a rubrica.
     */
    private PayrollEntry createEntryFromParsedLine(String documentoId,
            String tenantId,
            PdfLineParser.ParsedLine parsedLine,
            String referencia,
            String origem,
            int pagina,
            String mesPagamento) { // Ano Pagamento / Mês do documento
        // Validar código (obrigatório)
        if (parsedLine.getCodigo() == null || parsedLine.getCodigo().trim().isEmpty()) {
            log.warn("Código da rubrica é obrigatório. Entry não será criada.");
            return null;
        }

        // Normalizar valor (obrigatório)
        java.math.BigDecimal normalizedValue = normalizer.normalizeValue(parsedLine.getValorStr());
        if (normalizedValue == null) {
            log.warn("Não foi possível normalizar valor: {}. Entry não será criada.", parsedLine.getValorStr());
            return null;
        }

        // Normalizar referência (opcional - usa a do cabeçalho se não houver na linha)
        String normalizedReferencia = null;
        if (referencia != null && !referencia.trim().isEmpty()) {
            normalizedReferencia = normalizer.normalizeReference(referencia);
            if (normalizedReferencia == null) {
                log.warn("Não foi possível normalizar referência: {}. Entry será criada sem referência.", referencia);
            }
        }

        // Normalizar mês de pagamento (Ano Pagamento / Mês do documento)
        String normalizedMesPagamento = null;
        if (mesPagamento != null && !mesPagamento.trim().isEmpty()) {
            normalizedMesPagamento = normalizer.normalizeReference(mesPagamento);
            if (normalizedMesPagamento == null) {
                log.warn("Não foi possível normalizar mês de pagamento: {}. Entry será criada sem mês de pagamento.",
                        mesPagamento);
            }
        }

        // Descrição é opcional - pode ser null
        String descricao = parsedLine.getDescricao();
        if (descricao != null) {
            descricao = normalizer.normalizeDescription(descricao);
        }

        // Criar entry mesmo sem referência ou descrição (código e valor são
        // obrigatórios)
        return PayrollEntry.builder()
                .tenantId(tenantId)
                .documentoId(documentoId)
                .rubricaCodigo(parsedLine.getCodigo())
                .rubricaDescricao(descricao) // Pode ser null
                .referencia(normalizedReferencia) // Pode ser null - referência da rubrica
                .mesPagamento(normalizedMesPagamento) // Ano Pagamento / Mês do documento
                .valor(normalizedValue)
                .origem(origem)
                .pagina(pagina)
                .build();
    }

    /**
     * Verifica se o texto extraído do PDF é legível e utilizável para parsing via regex.
     * PDFs com fontes sem mapeamento Unicode (ex: contracheques antigos da CAIXA/APCEF)
     * geram texto com caracteres aleatórios que passam no check de tamanho mas são ilegíveis.
     *
     * Critérios:
     * 1. Texto não pode ser nulo ou muito curto (< MIN_TEXT_LENGTH_FOR_PDF)
     * 2. Proporção de caracteres alfanuméricos + espaço deve ser >= MIN_ALPHANUMERIC_RATIO
     * 3. Se a proporção for limítrofe, verifica a presença de palavras-chave de contracheque
     *
     * @param text texto extraído do PDF pelo PDFBox
     * @return true se o texto é legível e pode ser processado por regex
     */
    private boolean isTextReadable(String text) {
        if (text == null || text.trim().length() < MIN_TEXT_LENGTH_FOR_PDF) {
            return false;
        }

        String trimmed = text.trim();

        // Proporção de caracteres alfanuméricos + espaço
        long readableChars = trimmed.chars()
                .filter(c -> Character.isLetterOrDigit(c) || Character.isWhitespace(c)
                        || c == '.' || c == ',' || c == '/' || c == '-')
                .count();
        double ratio = (double) readableChars / trimmed.length();

        // Se a proporção é muito alta, o texto é claramente legível
        if (ratio >= 0.7) {
            return true;
        }

        // Se está abaixo do mínimo, o texto é claramente ilegível (fontes sem Unicode mapping)
        if (ratio < MIN_ALPHANUMERIC_RATIO) {
            log.info("📛 Texto com baixa proporção alfanumérica ({}% de {} chars). " +
                    "Provável PDF com fontes sem mapeamento Unicode.",
                    String.format("%.1f", ratio * 100), trimmed.length());
            return false;
        }

        // Zona intermediária (0.5 - 0.7): verificar presença de palavras-chave
        String upper = trimmed.toUpperCase();
        for (String keyword : PAYROLL_KEYWORDS) {
            if (upper.contains(keyword)) {
                return true;
            }
        }

        log.info("📛 Texto sem palavras-chave reconhecíveis (proporção alfanumérica: {}%). " +
                "Provável PDF com fontes sem mapeamento Unicode.",
                String.format("%.1f", ratio * 100));
        return false;
    }

    // ==================== PROCESSING LOG HELPERS ====================

    private void addEvent(PayrollDocument document, ProcessingEventType type,
                          ProcessingEventLevel level, Integer page, String message,
                          Map<String, Object> details) {
        ProcessingEvent event = ProcessingEvent.builder()
                .timestamp(Instant.now())
                .type(type)
                .level(level)
                .page(page)
                .message(message)
                .details(details)
                .build();
        synchronized (document.getProcessingLog()) {
            document.getProcessingLog().add(event);
        }
    }

    private void addInfoEvent(PayrollDocument document, Integer page,
                              ProcessingEventType type, String message) {
        addEvent(document, type, ProcessingEventLevel.INFO, page, message, null);
    }

    private void addInfoEvent(PayrollDocument document, Integer page,
                              ProcessingEventType type, String message,
                              Map<String, Object> details) {
        addEvent(document, type, ProcessingEventLevel.INFO, page, message, details);
    }

    private void addWarnEvent(PayrollDocument document, Integer page,
                              ProcessingEventType type, String message,
                              Map<String, Object> details) {
        addEvent(document, type, ProcessingEventLevel.WARN, page, message, details);
    }

    private void addErrorEvent(PayrollDocument document, Integer page,
                               ProcessingEventType type, String message,
                               Map<String, Object> details) {
        addEvent(document, type, ProcessingEventLevel.ERROR, page, message, details);
    }

    /**
     * Salva o documento intermediariamente para persistir o processingLog acumulado.
     * Permite que o frontend faça polling e veja o progresso em tempo real.
     */
    private Mono<Void> saveIntermediateProgress(PayrollDocument document) {
        return documentRepository.save(document)
                .doOnSuccess(saved -> log.info("💾 Progresso intermediário salvo — {} eventos no processingLog",
                        saved.getProcessingLog().size()))
                .doOnError(error -> log.warn("⚠️ Falha ao salvar progresso intermediário: {}", error.getMessage()))
                .onErrorResume(error -> Mono.just(document))
                .then();
    }

    // ==================== FIM PROCESSING LOG HELPERS ====================

    /**
     * Verifica se o PDF precisa de extração de texto de imagem verificando o texto
     * da primeira página.
     */
    private Mono<Boolean> checkIfNeedsImageTextExtraction(byte[] pdfBytes, int totalPages) {
        if (totalPages == 0) {
            return Mono.just(false);
        }

        // Verificar apenas a primeira página para determinar se precisa de extração de
        // texto de imagem
        return pdfService.extractTextFromPage(new ByteArrayInputStream(pdfBytes), 1)
                .map(pageText -> {
                    boolean needsImageTextExtraction = !isTextReadable(pageText);
                    log.info("Primeira página tem {} caracteres (legível: {}). Precisa de extração de texto de imagem: {}",
                            pageText != null ? pageText.trim().length() : 0,
                            !needsImageTextExtraction,
                            needsImageTextExtraction);
                    return needsImageTextExtraction;
                })
                .onErrorReturn(true); // Se houver erro, assumir que precisa de extração de texto de imagem
    }

    /**
     * Valida uma entry verificando se a rubrica existe no banco.
     * Retorna a entry se válida, ou null se a rubrica não for encontrada.
     */
    private Mono<PayrollEntry> validateEntry(PayrollEntry entry) {
        return rubricaValidator.validateRubrica(entry.getRubricaCodigo(), entry.getRubricaDescricao())
                .map(rubrica -> {
                    log.debug("Rubrica {} validada: {}", entry.getRubricaCodigo(), rubrica.getDescricao());
                    return entry;
                })
                .switchIfEmpty(Mono.defer(() -> {
                    log.warn("Rubrica {} não encontrada ou inativa. Entry ignorada.", entry.getRubricaCodigo());
                    return Mono.empty();
                }));
    }

    /**
     * Verifica se a extração do IR via iText retornou dados suficientes.
     * Considera insuficiente quando não há identificador (CPF ou ano-calendário)
     * nem nenhum valor monetário relevante.
     */
    private boolean isIncomeTaxInfoSufficient(
            br.com.verticelabs.pdfprocessor.domain.service.IncomeTaxDeclarationService.IncomeTaxInfo info) {
        return br.com.verticelabs.pdfprocessor.infrastructure.incometax.IncomeTaxGeminiHelper
                .isIncomeTaxInfoSufficient(info);
    }

    /**
     * Verifica se o PDF de IR é digitalizado (sem texto embutido legível).
     */
    private Mono<Boolean> isIncomeTaxPdfScanned(byte[] pdfBytes) {
        return pdfService.getTotalPages(new ByteArrayInputStream(pdfBytes))
                .flatMap(totalPages -> Flux.range(1, totalPages)
                        .concatMap(page -> pdfService.extractTextFromPage(
                                        new ByteArrayInputStream(pdfBytes), page)
                                .defaultIfEmpty(""))
                        .collectList()
                        .map(pages -> !isIncomeTaxTextReadable(String.join("\n", pages))));
    }

    private boolean isIncomeTaxTextReadable(String text) {
        if (!isTextReadable(text)) {
            return false;
        }
        String upper = text.toUpperCase();
        if (!upper.contains("RESUMO")) {
            return false;
        }
        for (String keyword : INCOME_TAX_KEYWORDS) {
            if (upper.contains(keyword)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Usa Gemini 2.5 para extrair IR. PDFs digitalizados usam Pro e percorrem as últimas páginas.
     */
    private Mono<br.com.verticelabs.pdfprocessor.domain.service.IncomeTaxDeclarationService.IncomeTaxInfo>
            extractIncomeTaxWithGemini(PayrollDocument document, byte[] pdfBytes, boolean scannedPdf) {

        if (!aiPdfExtractionService.isEnabled()) {
            log.warn("⚠️ Gemini AI desabilitado — fallback IR não será executado.");
            return Mono.empty();
        }

        String modelForIr = scannedPdf
                ? aiPdfExtractionService.getFallbackModelName()
                : aiPdfExtractionService.getPrimaryModelName();

        log.info("🤖 Acionando Gemini 2.5 [{}] para IR (digitalizado={})...", modelForIr, scannedPdf);

        addInfoEvent(document, null, ProcessingEventType.GEMINI_EXTRACTION_STARTED,
                String.format("Extração de IR via Gemini 2.5 [%s]%s.",
                        modelForIr, scannedPdf ? " — PDF digitalizado" : " — fallback iText"),
                Map.of("model", modelForIr, "scannedPdf", scannedPdf));

        return resolveCandidateResumoPages(pdfBytes, scannedPdf)
                .flatMap(pages -> tryGeminiIrExtractionOnPages(document, pdfBytes, pages, scannedPdf))
                .flatMap(irInfo -> enrichIrWithPagamentosAndDependentes(document, pdfBytes, irInfo, scannedPdf));
    }

    private Mono<br.com.verticelabs.pdfprocessor.domain.service.IncomeTaxDeclarationService.IncomeTaxInfo>
            extractIncomeTaxWithGemini(PayrollDocument document, byte[] pdfBytes) {
        return extractIncomeTaxWithGemini(document, pdfBytes, false);
    }

    private Mono<List<Integer>> resolveCandidateResumoPages(byte[] pdfBytes, boolean scannedPdf) {
        return extractAllPagesTextForIrSelector(pdfBytes)
                .flatMap(allPagesText -> {
                    var vigente = IrpfEntregaVigenteSelector.selecionarVigente(allPagesText);
                    if (vigente.isPresent() && vigente.get().resumoPage() != null) {
                        int resumo = vigente.get().resumoPage();
                        List<Integer> pages = new ArrayList<>();
                        pages.add(resumo);
                        // Fallback vizinho útil em layouts em que RESUMO começa na página anterior
                        if (resumo > 1) {
                            pages.add(resumo - 1);
                        }
                        log.info(
                                "📄 Candidatas RESUMO pela entrega vigente (tipo={}, págs {}-{}): {}",
                                vigente.get().tipoDeclaracao(),
                                vigente.get().startPage(),
                                vigente.get().endPage(),
                                pages);
                        return Mono.just(pages);
                    }
                    return pdfService.getTotalPages(new ByteArrayInputStream(pdfBytes))
                            .map(totalPages -> {
                                if (scannedPdf) {
                                    List<Integer> pages = new ArrayList<>();
                                    int start = Math.max(1, totalPages - SCANNED_IR_RESUMO_PAGE_LOOKBACK + 1);
                                    for (int p = totalPages; p >= start; p--) {
                                        pages.add(p);
                                    }
                                    log.info("📄 PDF digitalizado: candidatas RESUMO = {} (de {} páginas)",
                                            pages, totalPages);
                                    return pages;
                                }
                                return List.of(Math.max(1, totalPages));
                            });
                });
    }

    private Mono<String> extractAllPagesTextForIrSelector(byte[] pdfBytes) {
        return pdfService.getTotalPages(new ByteArrayInputStream(pdfBytes))
                .flatMap(totalPages -> Flux.range(1, totalPages)
                        .concatMap(page -> pdfService
                                .extractTextFromPage(new ByteArrayInputStream(pdfBytes), page)
                                .defaultIfEmpty("")
                                .map(text -> "=== PAGINA " + page + " ===\n" + text + "\n"))
                        .collectList()
                        .map(parts -> String.join("", parts)));
    }

    private Mono<br.com.verticelabs.pdfprocessor.domain.service.IncomeTaxDeclarationService.IncomeTaxInfo>
            tryGeminiIrExtractionOnPages(
                    PayrollDocument document, byte[] pdfBytes, List<Integer> candidatePages, boolean scannedPdf) {

        return Flux.fromIterable(candidatePages)
                .concatMap(page -> {
                    Mono<br.com.verticelabs.pdfprocessor.domain.service.IncomeTaxDeclarationService.IncomeTaxInfo> multiPageFirst =
                            scannedPdf && page > 1
                                    ? extractIncomeTaxFromGeminiMultiPage(document, pdfBytes, page - 1, page, scannedPdf)
                                    : Mono.empty();
                    return multiPageFirst
                            .switchIfEmpty(extractIncomeTaxFromGeminiPage(document, pdfBytes, page, true, scannedPdf))
                            .switchIfEmpty(extractIncomeTaxFromGeminiPage(document, pdfBytes, page, false, scannedPdf))
                            .switchIfEmpty(!scannedPdf && page > 1
                                    ? extractIncomeTaxFromGeminiMultiPage(document, pdfBytes, page - 1, page, scannedPdf)
                                    : Mono.empty());
                })
                .next();
    }

    private Mono<br.com.verticelabs.pdfprocessor.domain.service.IncomeTaxDeclarationService.IncomeTaxInfo>
            extractIncomeTaxFromGeminiMultiPage(
                    PayrollDocument document, byte[] pdfBytes, int pageBefore, int pageAfter, boolean scannedPdf) {

        String modelName = aiPdfExtractionService.getFallbackModelName();
        log.info("🤖 Gemini IR multi-página: {}+{} com {}...", pageBefore, pageAfter, modelName);
        long start = System.currentTimeMillis();

        return saveIntermediateProgress(document)
                .then(aiPdfExtractionService.extractIncomeTaxDataMultiPageWithPro(
                        pdfBytes, List.of(pageBefore, pageAfter)))
                .flatMap(jsonResponse -> {
                    long elapsed = System.currentTimeMillis() - start;
                    if (jsonResponse == null || jsonResponse.trim().isEmpty()) {
                        return Mono.empty();
                    }

                    var irInfo = GeminiResponseParser.parseIncomeTaxResponse(jsonResponse);
                    if (irInfo == null || !isIncomeTaxInfoSufficient(irInfo)) {
                        log.warn("⚠️ Gemini [{}] págs. {}+{}: dados insuficientes ({}ms)",
                                modelName, pageBefore, pageAfter, elapsed);
                        return Mono.empty();
                    }

                    log.info("✅ Gemini 2.5 [{}] extraiu IR nas págs. {}+{} em {}ms",
                            modelName, pageBefore, pageAfter, elapsed);
                    addInfoEvent(document, pageAfter, ProcessingEventType.GEMINI_EXTRACTION_COMPLETED,
                            String.format("Gemini 2.5 [%s] extraiu IR (págs. %d+%d). cpf=%s, ano=%s, total=%s",
                                    modelName, pageBefore, pageAfter, irInfo.getCpf(),
                                    irInfo.getAnoCalendario(), irInfo.getTotalImpostoDevido()),
                            Map.of("model", modelName, "scannedPdf", scannedPdf,
                                    "processingTimeMs", elapsed, "resumoPage", pageAfter,
                                    "multiPage", true));
                    return Mono.just(irInfo);
                })
                .onErrorResume(e -> {
                    log.error("❌ Gemini [{}] págs. {}+{}: {}", modelName, pageBefore, pageAfter, e.getMessage());
                    return Mono.empty();
                });
    }

    private Mono<br.com.verticelabs.pdfprocessor.domain.service.IncomeTaxDeclarationService.IncomeTaxInfo>
            extractIncomeTaxFromGeminiPage(
                    PayrollDocument document, byte[] pdfBytes, int resumoPage,
                    boolean useProModel, boolean scannedPdf) {

        String modelName = useProModel
                ? aiPdfExtractionService.getFallbackModelName()
                : aiPdfExtractionService.getPrimaryModelName();

        log.info("🤖 Gemini IR: página {} com {}...", resumoPage, modelName);
        long start = System.currentTimeMillis();

        Mono<String> geminiCall = useProModel
                ? aiPdfExtractionService.extractIncomeTaxDataWithPro(pdfBytes, resumoPage)
                : aiPdfExtractionService.extractIncomeTaxData(pdfBytes, resumoPage);

        return saveIntermediateProgress(document)
                .then(geminiCall)
                .flatMap(jsonResponse -> {
                    long elapsed = System.currentTimeMillis() - start;
                    if (jsonResponse == null || jsonResponse.trim().isEmpty()) {
                        return Mono.empty();
                    }

                    var irInfo = GeminiResponseParser.parseIncomeTaxResponse(jsonResponse);
                    if (irInfo == null || !isIncomeTaxInfoSufficient(irInfo)) {
                        log.warn("⚠️ Gemini [{}] pág. {}: dados insuficientes ({}ms)", modelName, resumoPage, elapsed);
                        return Mono.empty();
                    }

                    log.info("✅ Gemini 2.5 [{}] extraiu IR na pág. {} em {}ms", modelName, resumoPage, elapsed);
                    addInfoEvent(document, resumoPage, ProcessingEventType.GEMINI_EXTRACTION_COMPLETED,
                            String.format("Gemini 2.5 [%s] extraiu IR (pág. %d). cpf=%s, ano=%s, total=%s",
                                    modelName, resumoPage, irInfo.getCpf(),
                                    irInfo.getAnoCalendario(), irInfo.getTotalImpostoDevido()),
                            Map.of("model", modelName, "scannedPdf", scannedPdf,
                                    "processingTimeMs", elapsed, "resumoPage", resumoPage));
                    return Mono.just(irInfo);
                })
                .onErrorResume(e -> {
                    log.error("❌ Gemini [{}] pág. {}: {}", modelName, resumoPage, e.getMessage());
                    return Mono.empty();
                });
    }

    /**
     * Após o RESUMO: em PDF digitalizado (ou quando listas vazias), extrai PAGAMENTOS EFETUADOS,
     * FONTES PAGADORAS PJ e DEPENDENTES via Gemini para alimentar a simulação Completa.
     */
    private Mono<br.com.verticelabs.pdfprocessor.domain.service.IncomeTaxDeclarationService.IncomeTaxInfo>
            enrichIrWithPagamentosAndDependentes(
                    PayrollDocument document,
                    byte[] pdfBytes,
                    br.com.verticelabs.pdfprocessor.domain.service.IncomeTaxDeclarationService.IncomeTaxInfo irInfo,
                    boolean scannedPdf) {

        boolean needsPagamentos = scannedPdf
                || irInfo.getPagamentosEfetuados() == null
                || irInfo.getPagamentosEfetuados().isEmpty();
        boolean needsFontes = scannedPdf
                || irInfo.getFontesPagadoras() == null
                || irInfo.getFontesPagadoras().isEmpty();
        boolean needsDependentes = scannedPdf
                || irInfo.getDependentes() == null
                || irInfo.getDependentes().isEmpty()
                || irInfo.getTotalDeducaoDependentes() == null;

        if (!needsPagamentos && !needsFontes && !needsDependentes) {
            return Mono.just(irInfo);
        }

        Mono<br.com.verticelabs.pdfprocessor.domain.service.IncomeTaxDeclarationService.IncomeTaxInfo> base =
                needsPagamentos
                        ? extractPagamentosViaGemini(document, pdfBytes, irInfo)
                        : Mono.just(irInfo);

        return base
                .flatMap(withPag -> needsFontes
                        ? extractFontesViaGemini(document, pdfBytes, withPag)
                        : Mono.just(withPag))
                .flatMap(withFontes -> needsDependentes
                        ? extractDependentesViaGemini(document, pdfBytes, withFontes)
                        : Mono.just(withFontes));
    }

    private Mono<br.com.verticelabs.pdfprocessor.domain.service.IncomeTaxDeclarationService.IncomeTaxInfo>
            extractFontesViaGemini(
                    PayrollDocument document,
                    byte[] pdfBytes,
                    br.com.verticelabs.pdfprocessor.domain.service.IncomeTaxDeclarationService.IncomeTaxInfo irInfo) {

        // Tabela de fontes costuma estar na página 1; tenta página 2 se a 1 falhar
        return Flux.just(1, 2)
                .concatMap(page -> aiPdfExtractionService
                        .extractIncomeTaxFontesWithPro(pdfBytes, page)
                        .map(GeminiResponseParser::parseFontesResponse)
                        .filter(list -> list != null && !list.isEmpty())
                        .doOnNext(list -> log.info(
                                "✅ Gemini FONTES pág. {}: {} fonte(s)", page, list.size()))
                        .onErrorResume(e -> {
                            log.warn("⚠️ Gemini FONTES pág. {}: {}", page, e.getMessage());
                            return Mono.empty();
                        }))
                .next()
                .map(fontes -> {
                    addInfoEvent(document, 1, ProcessingEventType.GEMINI_EXTRACTION_COMPLETED,
                            String.format("Gemini extraiu %d fonte(s) pagadora(s) PJ.", fontes.size()),
                            Map.of("fontesCount", fontes.size()));
                    return IncomeTaxGeminiHelper.withFontes(irInfo, fontes);
                })
                .defaultIfEmpty(irInfo)
                .onErrorResume(e -> {
                    log.warn("⚠️ Falha ao extrair FONTES via Gemini: {}", e.getMessage());
                    return Mono.just(irInfo);
                });
    }

    private Mono<br.com.verticelabs.pdfprocessor.domain.service.IncomeTaxDeclarationService.IncomeTaxInfo>
            extractPagamentosViaGemini(
                    PayrollDocument document,
                    byte[] pdfBytes,
                    br.com.verticelabs.pdfprocessor.domain.service.IncomeTaxDeclarationService.IncomeTaxInfo irInfo) {

        return pdfService.getTotalPages(new ByteArrayInputStream(pdfBytes))
                .flatMap(totalPages -> {
                    List<Integer> pages = new ArrayList<>();
                    int start = Math.max(1, totalPages - SCANNED_IR_PAGAMENTOS_PAGE_LOOKBACK + 1);
                    for (int p = start; p <= totalPages; p++) {
                        pages.add(p);
                    }
                    log.info("💳 Gemini PAGAMENTOS: candidatas = {} (de {} páginas)", pages, totalPages);

                    return Flux.fromIterable(pages)
                            .concatMap(page -> aiPdfExtractionService
                                    .extractIncomeTaxPagamentosWithPro(pdfBytes, page)
                                    .map(GeminiResponseParser::parsePagamentosResponse)
                                    .filter(list -> list != null && !list.isEmpty())
                                    .doOnNext(list -> log.info(
                                            "✅ Gemini PAGAMENTOS pág. {}: {} item(ns)", page, list.size()))
                                    .onErrorResume(e -> {
                                        log.warn("⚠️ Gemini PAGAMENTOS pág. {}: {}", page, e.getMessage());
                                        return Mono.empty();
                                    }))
                            .next()
                            .map(pagamentos -> {
                                addInfoEvent(document, null, ProcessingEventType.GEMINI_EXTRACTION_COMPLETED,
                                        String.format("Gemini extraiu %d pagamento(s) efetuado(s).",
                                                pagamentos.size()),
                                        Map.of("pagamentosCount", pagamentos.size()));
                                return IncomeTaxGeminiHelper.withPagamentos(irInfo, pagamentos);
                            })
                            .defaultIfEmpty(irInfo);
                })
                .onErrorResume(e -> {
                    log.warn("⚠️ Falha ao extrair PAGAMENTOS via Gemini: {}", e.getMessage());
                    return Mono.just(irInfo);
                });
    }

    private Mono<br.com.verticelabs.pdfprocessor.domain.service.IncomeTaxDeclarationService.IncomeTaxInfo>
            extractDependentesViaGemini(
                    PayrollDocument document,
                    byte[] pdfBytes,
                    br.com.verticelabs.pdfprocessor.domain.service.IncomeTaxDeclarationService.IncomeTaxInfo irInfo) {

        // Lista/total costumam estar na página 1; tenta também página 2 se a 1 falhar
        return Flux.just(1, 2)
                .concatMap(page -> aiPdfExtractionService
                        .extractIncomeTaxDependentesWithPro(pdfBytes, page)
                        .map(GeminiResponseParser::parseDependentesResponse)
                        .filter(res -> (res.dependentes() != null && !res.dependentes().isEmpty())
                                || res.totalDeducao() != null)
                        .doOnNext(res -> log.info(
                                "✅ Gemini DEPENDENTES pág. {}: {} pessoa(s), total={}",
                                page,
                                res.dependentes() != null ? res.dependentes().size() : 0,
                                res.totalDeducao()))
                        .onErrorResume(e -> {
                            log.warn("⚠️ Gemini DEPENDENTES pág. {}: {}", page, e.getMessage());
                            return Mono.empty();
                        }))
                .next()
                .map(res -> {
                    addInfoEvent(document, 1, ProcessingEventType.GEMINI_EXTRACTION_COMPLETED,
                            String.format("Gemini extraiu dependentes: %d pessoa(s), total=%s",
                                    res.dependentes() != null ? res.dependentes().size() : 0,
                                    res.totalDeducao()),
                            Map.of("dependentesCount",
                                    res.dependentes() != null ? res.dependentes().size() : 0));
                    return IncomeTaxGeminiHelper.withDependentes(
                            irInfo, res.dependentes(), res.totalDeducao());
                })
                .defaultIfEmpty(irInfo)
                .onErrorResume(e -> {
                    log.warn("⚠️ Falha ao extrair DEPENDENTES via Gemini: {}", e.getMessage());
                    return Mono.just(irInfo);
                });
    }

    /**
     * Processa Informe / Comprovante de Rendimentos Funcef (regex, sem Gemini).
     */
    private Mono<Long> processInformeRendimentosDocument(PayrollDocument document) {
        log.info("Processando Informe de Rendimentos: {}", document.getId());
        final long startTime = System.currentTimeMillis();

        return loadPdfFromGridFs(document.getOriginalFileId())
                .flatMap(pdfBytes -> pdfService.extractText(new ByteArrayInputStream(pdfBytes))
                        .flatMap(text -> {
                            InformeRendimentosData data = informeRendimentosFuncefExtractor.extract(text);
                            int infos = data.getInformacoesComplementares() != null
                                    ? data.getInformacoesComplementares().size() : 0;

                            document.setInformeRendimentosData(data);
                            if (data.getAnoCalendario() != null && !data.getAnoCalendario().isBlank()) {
                                try {
                                    document.setAnoDetectado(Integer.parseInt(data.getAnoCalendario().trim()));
                                } catch (NumberFormatException ignored) {
                                    // mantém ano atual
                                }
                            }
                            if ((document.getCpf() == null || document.getCpf().isBlank())
                                    && data.getCpfBeneficiario() != null) {
                                document.setCpf(data.getCpfBeneficiario().replaceAll("\\D", ""));
                            }

                            document.setStatus(DocumentStatus.PROCESSED);
                            document.setDataProcessamento(Instant.now());
                            document.setTotalEntries((long) infos);
                            document.setErro(null);

                            long elapsed = System.currentTimeMillis() - startTime;
                            addInfoEvent(document, null, ProcessingEventType.PROCESSING_COMPLETED,
                                    String.format(
                                            "Informe de Rendimentos extraído. ano=%s, processo(s)=%d, em %dms.",
                                            data.getAnoCalendario(), infos, elapsed),
                                    Map.of(
                                            "anoCalendario", data.getAnoCalendario() != null ? data.getAnoCalendario() : "",
                                            "informacoesComplementares", infos,
                                            "processingTimeMs", elapsed));

                            log.info("✅ Informe Rendimentos: cpf={}, ano={}, infos={}",
                                    data.getCpfBeneficiario(), data.getAnoCalendario(), infos);
                            return documentRepository.save(document).thenReturn((long) infos);
                        }))
                .onErrorResume(error -> {
                    log.error("Erro ao processar Informe de Rendimentos", error);
                    document.setStatus(DocumentStatus.ERROR);
                    document.setErro(error.getMessage());
                    addErrorEvent(document, null, ProcessingEventType.PROCESSING_FAILED,
                            "Erro no Informe de Rendimentos: " + error.getMessage(),
                            Map.of("errorMessage", String.valueOf(error.getMessage())));
                    return documentRepository.save(document).then(Mono.error(error));
                });
    }

    /**
     * Processa documentos de declaração de IR, extraindo informações específicas
     * (nome, CPF, exercício, ano-calendário, imposto devido) e salvando como
     * entries.
     *
     * <p>Fluxo: digitalizado → Gemini 2.5 Pro; digital → iText → Gemini 2.5 se insuficiente.</p>
     */
    private Mono<Long> processIncomeTaxDocument(PayrollDocument document) {
        log.info("Processando declaração de IR: {}", document.getId());

        // Usar o tenantId do documento em vez do contexto reativo (que pode estar
        // perdido no processamento assíncrono)
        String tenantId = document.getTenantId();
        if (tenantId == null || tenantId.isEmpty()) {
            log.error("TenantId não encontrado no documento: {}", document.getId());
            return Mono.error(new IllegalStateException("TenantId não encontrado no documento"));
        }

        return loadPdfFromGridFs(document.getOriginalFileId())
                .flatMap(pdfBytes -> isIncomeTaxPdfScanned(pdfBytes)
                        .flatMap(scanned -> {
                            if (scanned) {
                                log.info("📷 Declaração IR digitalizada detectada — pulando iText, usando Gemini 2.5 Pro.");
                                addInfoEvent(document, null, ProcessingEventType.TEXT_UNREADABLE,
                                        "PDF digitalizado detectado. Extração via Gemini 2.5 Pro (sem iText).",
                                        Map.of("scannedPdf", true));

                                if (!aiPdfExtractionService.isEnabled()) {
                                    return Mono.error(new IllegalStateException(
                                            "PDF digitalizado requer Gemini AI habilitado (gemini.enabled + config no banco)."));
                                }
                                return extractIncomeTaxWithGemini(document, pdfBytes, true)
                                        .switchIfEmpty(Mono.error(new IllegalStateException(
                                                "Gemini 2.5 não conseguiu extrair dados da declaração digitalizada.")));
                            }
                            return extractIncomeTaxWithITextThenGemini(document, pdfBytes);
                        }))
                .flatMap(incomeTaxInfo -> processIncomeTaxDocumentEntries(document, tenantId, incomeTaxInfo))
                .onErrorResume(error -> {
                    log.error("Erro ao processar declaração de IR", error);
                    document.setStatus(DocumentStatus.ERROR);
                    document.setErro(error.getMessage());
                    return documentRepository.save(document)
                            .then(Mono.error(error));
                });
    }

    private Mono<br.com.verticelabs.pdfprocessor.domain.service.IncomeTaxDeclarationService.IncomeTaxInfo>
            extractIncomeTaxWithITextThenGemini(PayrollDocument document, byte[] pdfBytes) {
        log.info("PDF carregado do GridFS. Extraindo informações da declaração de IR via iText...");

        addInfoEvent(document, null, ProcessingEventType.TEXT_EXTRACTED,
                "Iniciando extração de IR via iText.");

        return iTextIncomeTaxService.extractIncomeTaxInfo(new ByteArrayInputStream(pdfBytes))
                .flatMap(iTextInfo -> {
                    if (isIncomeTaxInfoSufficient(iTextInfo)) {
                        log.info("✅ iText extraiu dados suficientes de IR. cpf={}, anoCalendario={}",
                                iTextInfo.getCpf(), iTextInfo.getAnoCalendario());
                        addInfoEvent(document, null, ProcessingEventType.TEXT_EXTRACTED,
                                String.format("iText extraiu dados de IR com sucesso. cpf=%s, anoCalendario=%s, totalDevido=%s",
                                        iTextInfo.getCpf(), iTextInfo.getAnoCalendario(), iTextInfo.getTotalImpostoDevido()));
                        return Mono.just(iTextInfo);
                    }

                    log.warn("⚠️ iText retornou dados insuficientes de IR (cpf={}, anoCalendario={}). " +
                            "Acionando fallback Gemini...",
                            iTextInfo.getCpf(), iTextInfo.getAnoCalendario());
                    addWarnEvent(document, null, ProcessingEventType.TEXT_UNREADABLE,
                            String.format("iText retornou dados insuficientes (cpf=%s, anoCalendario=%s). " +
                                    "Acionando fallback Gemini 2.5.",
                                    iTextInfo.getCpf(), iTextInfo.getAnoCalendario()),
                            Map.of());

                    return extractIncomeTaxWithGemini(document, pdfBytes, false)
                            .switchIfEmpty(Mono.just(iTextInfo));
                })
                .onErrorResume(iTextError -> {
                    log.warn("⚠️ iText falhou ao extrair IR: {}. Acionando fallback Gemini...",
                            iTextError.getMessage());
                    addWarnEvent(document, null, ProcessingEventType.TEXT_UNREADABLE,
                            String.format("iText falhou: %s. Acionando fallback Gemini 2.5.", iTextError.getMessage()),
                            Map.of("errorMessage", iTextError.getMessage()));

                    return extractIncomeTaxWithGemini(document, pdfBytes, false)
                            .switchIfEmpty(Mono.error(iTextError));
                });
    }

    private Mono<Long> processIncomeTaxDocumentEntries(
            PayrollDocument document,
            String tenantId,
            br.com.verticelabs.pdfprocessor.domain.service.IncomeTaxDeclarationService.IncomeTaxInfo incomeTaxInfo) {
                    if (incomeTaxInfo.getCpf() != null && document.getCpf() != null) {
                        String cpfPdf = incomeTaxInfo.getCpf().replaceAll("\\D", "");
                        String cpfDoc = document.getCpf().replaceAll("\\D", "");
                        if (!cpfPdf.isBlank() && !cpfPdf.equals(cpfDoc)) {
                            return Mono.error(new DeclaracaoCpfMismatchException(
                                    document.getCpf(), incomeTaxInfo.getCpf()));
                        }
                    }

                    log.info("Informações extraídas da declaração de IR:");
                    log.info("  Nome: {}, CPF: {}, Exercício: {}, Ano-Calendário: {}",
                            incomeTaxInfo.getNome(), incomeTaxInfo.getCpf(),
                            incomeTaxInfo.getExercicio(), incomeTaxInfo.getAnoCalendario());
                    log.info(
                            "  Base Cálculo: {}, Devido: {}, Dedução: {}, Devido I: {}, Contribuição: {}, Devido II: {}, RRA: {}, Lei14754: {}, Total: {}, Saldo a Pagar: {}",
                            incomeTaxInfo.getBaseCalculoImposto(), incomeTaxInfo.getImpostoDevido(),
                            incomeTaxInfo.getDeducaoIncentivo(), incomeTaxInfo.getImpostoDevidoI(),
                            incomeTaxInfo.getContribuicaoPrevEmpregadorDomestico(), incomeTaxInfo.getImpostoDevidoII(),
                            incomeTaxInfo.getImpostoDevidoRRA(), incomeTaxInfo.getImpostoDevidoLei14754(),
                            incomeTaxInfo.getTotalImpostoDevido(),
                            incomeTaxInfo.getSaldoImpostoPagar());

                    // Criar entries para cada informação
                    List<PayrollEntry> entries = new ArrayList<>();
                    // Formato especial para IR: "exercicio-anoCalendario" (ex: "2016-2015")
                    // O frontend detecta quando o "mês" > 1000 e exibe como "Exercício 2016 / AC 2015"
                    String referencia;
                    if (incomeTaxInfo.getExercicio() != null && incomeTaxInfo.getAnoCalendario() != null) {
                        referencia = incomeTaxInfo.getExercicio() + "-" + incomeTaxInfo.getAnoCalendario();
                    } else if (incomeTaxInfo.getAnoCalendario() != null) {
                        referencia = incomeTaxInfo.getAnoCalendario() + "-00";
                    } else if (incomeTaxInfo.getExercicio() != null) {
                        referencia = incomeTaxInfo.getExercicio() + "-00";
                    } else {
                        referencia = null;
                    }

                    // Entry para Nome
                    if (incomeTaxInfo.getNome() != null && !incomeTaxInfo.getNome().trim().isEmpty()) {
                        entries.add(createEntry(tenantId, document.getId(), "IR_NOME", incomeTaxInfo.getNome(), null,
                                referencia));
                    }

                    // Entry para CPF
                    if (incomeTaxInfo.getCpf() != null && !incomeTaxInfo.getCpf().trim().isEmpty()) {
                        entries.add(createEntry(tenantId, document.getId(), "IR_CPF", incomeTaxInfo.getCpf(), null,
                                referencia));
                    }

                    // Entry para Exercício
                    if (incomeTaxInfo.getExercicio() != null && !incomeTaxInfo.getExercicio().trim().isEmpty()) {
                        entries.add(createEntry(tenantId, document.getId(), "IR_EXERCICIO",
                                incomeTaxInfo.getExercicio(), null, referencia));
                    }

                    // Entry para Ano-Calendário
                    if (incomeTaxInfo.getAnoCalendario() != null
                            && !incomeTaxInfo.getAnoCalendario().trim().isEmpty()) {
                        entries.add(createEntry(tenantId, document.getId(), "IR_ANO_CALENDARIO",
                                incomeTaxInfo.getAnoCalendario(), null, referencia));
                    }

                    // Entries para valores da seção IMPOSTO DEVIDO
                    if (incomeTaxInfo.getBaseCalculoImposto() != null) {
                        entries.add(createEntry(tenantId, document.getId(), "IR_BASE_CALCULO_IMPOSTO",
                                "Base de cálculo do imposto", incomeTaxInfo.getBaseCalculoImposto(), referencia));
                    }

                    if (incomeTaxInfo.getImpostoDevido() != null) {
                        entries.add(createEntry(tenantId, document.getId(), "IR_IMPOSTO_DEVIDO", "Imposto devido",
                                incomeTaxInfo.getImpostoDevido(), referencia));
                    }

                    if (incomeTaxInfo.getDeducaoIncentivo() != null) {
                        entries.add(createEntry(tenantId, document.getId(), "IR_DEDUCAO_INCENTIVO",
                                "Dedução de incentivo", incomeTaxInfo.getDeducaoIncentivo(), referencia));
                    }

                    if (incomeTaxInfo.getImpostoDevidoI() != null) {
                        entries.add(createEntry(tenantId, document.getId(), "IR_IMPOSTO_DEVIDO_I", "Imposto devido I",
                                incomeTaxInfo.getImpostoDevidoI(), referencia));
                    }

                    if (incomeTaxInfo.getContribuicaoPrevEmpregadorDomestico() != null) {
                        entries.add(createEntry(tenantId, document.getId(), "IR_CONTRIBUICAO_PREV_EMPREGADOR_DOMESTICO",
                                "Contribuição Prev. Empregador Doméstico",
                                incomeTaxInfo.getContribuicaoPrevEmpregadorDomestico(), referencia));
                    }

                    if (incomeTaxInfo.getImpostoDevidoII() != null) {
                        entries.add(createEntry(tenantId, document.getId(), "IR_IMPOSTO_DEVIDO_II", "Imposto devido II",
                                incomeTaxInfo.getImpostoDevidoII(), referencia));
                    }

                    if (incomeTaxInfo.getImpostoDevidoRRA() != null) {
                        entries.add(createEntry(tenantId, document.getId(), "IR_IMPOSTO_DEVIDO_RRA",
                                "Imposto devido RRA", incomeTaxInfo.getImpostoDevidoRRA(), referencia));
                    }

                    if (incomeTaxInfo.getImpostoDevidoLei14754() != null) {
                        entries.add(createEntry(tenantId, document.getId(), "IR_IMPOSTO_DEVIDO_LEI_14754",
                                "Imposto Lei 14.754/2023", incomeTaxInfo.getImpostoDevidoLei14754(),
                                referencia));
                    }

                    if (incomeTaxInfo.getTotalImpostoDevido() != null) {
                        entries.add(createEntry(tenantId, document.getId(), "IR_TOTAL_IMPOSTO_DEVIDO",
                                "Total do imposto devido", incomeTaxInfo.getTotalImpostoDevido(), referencia));
                    }

                    if (incomeTaxInfo.getSaldoImpostoPagar() != null) {
                        entries.add(createEntry(tenantId, document.getId(), "IR_SALDO_IMPOSTO_A_PAGAR",
                                "Saldo de imposto a pagar", incomeTaxInfo.getSaldoImpostoPagar(), referencia));
                    }

                    // --- NOVOS CAMPOS SALVOS ---

                    if (incomeTaxInfo.getRendimentosTributaveis() != null) {
                        entries.add(createEntry(tenantId, document.getId(), "IR_RENDIMENTOS_TRIBUTAVEIS",
                                "Rendimentos Tributáveis", incomeTaxInfo.getRendimentosTributaveis(), referencia));
                    }

                    if (incomeTaxInfo.getDeducoes() != null) {
                        entries.add(createEntry(tenantId, document.getId(), "IR_DEDUCOES",
                                "Deduções Totais", incomeTaxInfo.getDeducoes(), referencia));
                    }

                    if (incomeTaxInfo.getImpostoRetidoFonteTitular() != null) {
                        entries.add(createEntry(tenantId, document.getId(), "IR_IMPOSTO_RETIDO_FONTE",
                                "Imposto Retido na Fonte (Titular)", incomeTaxInfo.getImpostoRetidoFonteTitular(),
                                referencia));
                    }

                    if (incomeTaxInfo.getImpostoPagoTotal() != null) {
                        entries.add(createEntry(tenantId, document.getId(), "IR_IMPOSTO_PAGO_TOTAL",
                                "Total do Imposto Pago", incomeTaxInfo.getImpostoPagoTotal(), referencia));
                    }

                    if (incomeTaxInfo.getImpostoRestituir() != null) {
                        entries.add(createEntry(tenantId, document.getId(), "IR_IMPOSTO_RESTITUIR",
                                "Imposto a Restituir", incomeTaxInfo.getImpostoRestituir(), referencia));
                    }

                    // --- CAMPOS INDIVIDUAIS DE DEDUÇÕES ---

                    if (incomeTaxInfo.getDeducoesContribPrevOficial() != null) {
                        entries.add(createEntry(tenantId, document.getId(), "IR_DEDUCOES_CONTRIB_PREV_OFICIAL",
                                "Contribuição à previdência oficial e complementar pública (limite patrocinador)",
                                incomeTaxInfo.getDeducoesContribPrevOficial(), referencia));
                    }

                    if (incomeTaxInfo.getDeducoesContribPrevRRA() != null) {
                        entries.add(createEntry(tenantId, document.getId(), "IR_DEDUCOES_CONTRIB_PREV_RRA",
                                "Contribuição à previdência oficial (RRA)",
                                incomeTaxInfo.getDeducoesContribPrevRRA(), referencia));
                    }

                    if (incomeTaxInfo.getDeducoesContribPrevCompl() != null) {
                        entries.add(createEntry(tenantId, document.getId(), "IR_DEDUCOES_CONTRIB_PREV_COMPL",
                                "Contribuição à previdência complementar/privada/Fapi",
                                incomeTaxInfo.getDeducoesContribPrevCompl(), referencia));
                    }

                    if (incomeTaxInfo.getDeducoesDependentes() != null) {
                        entries.add(createEntry(tenantId, document.getId(), "IR_DEDUCOES_DEPENDENTES",
                                "Dependentes", incomeTaxInfo.getDeducoesDependentes(), referencia));
                    }

                    if (incomeTaxInfo.getDeducoesInstrucao() != null) {
                        entries.add(createEntry(tenantId, document.getId(), "IR_DEDUCOES_INSTRUCAO",
                                "Despesas com instrução", incomeTaxInfo.getDeducoesInstrucao(), referencia));
                    }

                    if (incomeTaxInfo.getDeducoesMedicas() != null) {
                        entries.add(createEntry(tenantId, document.getId(), "IR_DEDUCOES_MEDICAS",
                                "Despesas médicas", incomeTaxInfo.getDeducoesMedicas(), referencia));
                    }

                    if (incomeTaxInfo.getDeducoesPensaoJudicial() != null) {
                        entries.add(createEntry(tenantId, document.getId(), "IR_DEDUCOES_PENSAO_JUDICIAL",
                                "Pensão alimentícia judicial", incomeTaxInfo.getDeducoesPensaoJudicial(), referencia));
                    }

                    if (incomeTaxInfo.getDeducoesPensaoEscritura() != null) {
                        entries.add(createEntry(tenantId, document.getId(), "IR_DEDUCOES_PENSAO_ESCRITURA",
                                "Pensão alimentícia por escritura pública",
                                incomeTaxInfo.getDeducoesPensaoEscritura(), referencia));
                    }

                    if (incomeTaxInfo.getDeducoesPensaoRRA() != null) {
                        entries.add(createEntry(tenantId, document.getId(), "IR_DEDUCOES_PENSAO_RRA",
                                "Pensão alimentícia judicial (RRA)",
                                incomeTaxInfo.getDeducoesPensaoRRA(), referencia));
                    }

                    if (incomeTaxInfo.getDeducoesLivroCaixa() != null) {
                        entries.add(createEntry(tenantId, document.getId(), "IR_DEDUCOES_LIVRO_CAIXA",
                                "Livro caixa", incomeTaxInfo.getDeducoesLivroCaixa(), referencia));
                    }

                    // --- CAMPOS INDIVIDUAIS DE IMPOSTO PAGO ---

                    if (incomeTaxInfo.getImpostoRetidoFonteDependentes() != null) {
                        entries.add(createEntry(tenantId, document.getId(), "IR_IMPOSTO_RETIDO_FONTE_DEPENDENTES",
                                "Imp. retido na fonte dos dependentes",
                                incomeTaxInfo.getImpostoRetidoFonteDependentes(), referencia));
                    }

                    if (incomeTaxInfo.getCarneLeaoTitular() != null) {
                        entries.add(createEntry(tenantId, document.getId(), "IR_CARNE_LEAO_TITULAR",
                                "Carnê-Leão do titular", incomeTaxInfo.getCarneLeaoTitular(), referencia));
                    }

                    if (incomeTaxInfo.getCarneLeaoDependentes() != null) {
                        entries.add(createEntry(tenantId, document.getId(), "IR_CARNE_LEAO_DEPENDENTES",
                                "Carnê-Leão dos dependentes", incomeTaxInfo.getCarneLeaoDependentes(), referencia));
                    }

                    if (incomeTaxInfo.getImpostoComplementar() != null) {
                        entries.add(createEntry(tenantId, document.getId(), "IR_IMPOSTO_COMPLEMENTAR",
                                "Imposto complementar", incomeTaxInfo.getImpostoComplementar(), referencia));
                    }

                    if (incomeTaxInfo.getImpostoPagoExterior() != null) {
                        entries.add(createEntry(tenantId, document.getId(), "IR_IMPOSTO_PAGO_EXTERIOR",
                                "Imposto pago no exterior", incomeTaxInfo.getImpostoPagoExterior(), referencia));
                    }

                    if (incomeTaxInfo.getImpostoRetidoFonteLei11033() != null) {
                        entries.add(createEntry(tenantId, document.getId(), "IR_IMPOSTO_RETIDO_FONTE_LEI_11033",
                                "Imposto retido na fonte (Lei nº 11.033/2004)",
                                incomeTaxInfo.getImpostoRetidoFonteLei11033(), referencia));
                    }

                    if (incomeTaxInfo.getImpostoRetidoRRA() != null) {
                        entries.add(createEntry(tenantId, document.getId(), "IR_IMPOSTO_RETIDO_RRA",
                                "Imposto retido RRA", incomeTaxInfo.getImpostoRetidoRRA(), referencia));
                    }

                    // --- CAMPOS EXCLUSIVOS 2017+ (DESCONTO SIMPLIFICADO) ---

                    if (incomeTaxInfo.getDescontoSimplificado() != null) {
                        entries.add(createEntry(tenantId, document.getId(), "IR_DESCONTO_SIMPLIFICADO",
                                "Desconto Simplificado", incomeTaxInfo.getDescontoSimplificado(), referencia));
                    }

                    if (incomeTaxInfo.getAliquotaEfetiva() != null) {
                        entries.add(createEntry(tenantId, document.getId(), "IR_ALIQUOTA_EFETIVA",
                                "Alíquota efetiva (%)", incomeTaxInfo.getAliquotaEfetiva(), referencia));
                    }

                    // --- NOVOS CAMPOS DE IDENTIFICAÇÃO E RESUMO ---

                    // Tipo de tributação — informação crítica solicitada
                    if (incomeTaxInfo.getTipoTributacao() != null) {
                        entries.add(createEntry(tenantId, document.getId(), "IR_TIPO_TRIBUTACAO",
                                incomeTaxInfo.getTipoTributacao(), null, referencia));
                    }

                    if (incomeTaxInfo.getDataNascimento() != null && !incomeTaxInfo.getDataNascimento().isEmpty()) {
                        entries.add(createEntry(tenantId, document.getId(), "IR_DATA_NASCIMENTO",
                                incomeTaxInfo.getDataNascimento(), null, referencia));
                    }

                    if (incomeTaxInfo.getTituloEleitoral() != null && !incomeTaxInfo.getTituloEleitoral().isEmpty()) {
                        entries.add(createEntry(tenantId, document.getId(), "IR_TITULO_ELEITORAL",
                                incomeTaxInfo.getTituloEleitoral(), null, referencia));
                    }

                    if (incomeTaxInfo.getTipoDeclaracao() != null && !incomeTaxInfo.getTipoDeclaracao().isEmpty()) {
                        entries.add(createEntry(tenantId, document.getId(), "IR_TIPO_DECLARACAO",
                                incomeTaxInfo.getTipoDeclaracao(), null, referencia));
                    }

                    if (incomeTaxInfo.getDataEntrega() != null && !incomeTaxInfo.getDataEntrega().isEmpty()) {
                        entries.add(createEntry(tenantId, document.getId(), "IR_DATA_ENTREGA",
                                incomeTaxInfo.getDataEntrega(), null, referencia));
                    }

                    // Evolução patrimonial
                    if (incomeTaxInfo.getBensAnterior() != null) {
                        entries.add(createEntry(tenantId, document.getId(), "IR_BENS_DIREITOS_ANTERIOR",
                                "Bens e direitos 31/12 (ano anterior)", incomeTaxInfo.getBensAnterior(), referencia));
                    }

                    if (incomeTaxInfo.getBensAtual() != null) {
                        entries.add(createEntry(tenantId, document.getId(), "IR_BENS_DIREITOS_ATUAL",
                                "Bens e direitos 31/12 (ano atual)", incomeTaxInfo.getBensAtual(), referencia));
                    }

                    if (incomeTaxInfo.getDividasAnterior() != null) {
                        entries.add(createEntry(tenantId, document.getId(), "IR_DIVIDAS_ANTERIOR",
                                "Dívidas e ônus reais 31/12 (ano anterior)", incomeTaxInfo.getDividasAnterior(), referencia));
                    }

                    if (incomeTaxInfo.getDividasAtual() != null) {
                        entries.add(createEntry(tenantId, document.getId(), "IR_DIVIDAS_ATUAL",
                                "Dívidas e ônus reais 31/12 (ano atual)", incomeTaxInfo.getDividasAtual(), referencia));
                    }

                    // Outras informações do RESUMO
                    if (incomeTaxInfo.getRendimentosIsentos() != null) {
                        entries.add(createEntry(tenantId, document.getId(), "IR_RENDIMENTOS_ISENTOS",
                                "Rendimentos isentos e não tributáveis", incomeTaxInfo.getRendimentosIsentos(), referencia));
                    }

                    if (incomeTaxInfo.getRendimentosTributacaoExclusiva() != null) {
                        entries.add(createEntry(tenantId, document.getId(), "IR_RENDIMENTOS_TRIB_EXCLUSIVA",
                                "Rendimentos sujeitos à tributação exclusiva/definitiva",
                                incomeTaxInfo.getRendimentosTributacaoExclusiva(), referencia));
                    }

                    // Pagamentos efetuados
                    if (incomeTaxInfo.getPagamentosEfetuados() != null) {
                        for (var pagamento : incomeTaxInfo.getPagamentosEfetuados()) {
                            String rubricaCodigo = "IR_PAGAMENTO_" + pagamento.getCodigo();
                            String descricao = "Pagamento cód." + pagamento.getCodigo()
                                    + " - " + pagamento.getNomeBeneficiario()
                                    + " (" + pagamento.getCpfCnpj() + ")";
                            entries.add(createEntry(tenantId, document.getId(), rubricaCodigo,
                                    descricao, pagamento.getValorPago(), referencia));
                        }
                    }

                    log.info("Criadas {} entries para declaração de IR", entries.size());

                    // Atualizar irpfData com todos os campos extraídos (independente de entries).
                    // Reprocessar não apaga os ajustes manuais da simulação.
                    IrpfDeclaracaoData irpfExtraido = irpfDeclaracaoDataMapper.fromIncomeTaxInfo(incomeTaxInfo);
                    br.com.verticelabs.pdfprocessor.application.incometax.AjusteSimulacaoIrpf.preservar(
                            document.getIrpfData(), irpfExtraido);
                    document.setIrpfData(irpfExtraido);
                    log.info("✅ irpfData atualizado com dados extraídos (pagamentos={}, doações={})",
                            incomeTaxInfo.getPagamentosEfetuados() != null
                                    ? incomeTaxInfo.getPagamentosEfetuados().size() : 0,
                            incomeTaxInfo.getDoacoesEfetuadas() != null
                                    ? incomeTaxInfo.getDoacoesEfetuadas().size() : 0);

                    // Salvar entries (ou apenas o documento se entries vazio)
                    if (entries.isEmpty()) {
                        log.warn("Nenhuma informação foi extraída da declaração de IR");
                        document.setStatus(DocumentStatus.PROCESSED);
                        document.setDataProcessamento(Instant.now());
                        document.setTotalEntries(0L);
                        return documentRepository.save(document).thenReturn(0L);
                    }

                    return entryRepository.saveAll(Flux.fromIterable(entries))
                            .count()
                            .doOnNext(count -> {
                                log.info("✅ {} entries de declaração de IR salvas com sucesso", count);
                            })
                            .flatMap(count -> {
                                log.info("Processamento da declaração de IR concluído. Total de entries: {}", count);

                                document.setStatus(DocumentStatus.PROCESSED);
                                document.setDataProcessamento(Instant.now());
                                document.setTotalEntries(count);

                                // Atualizar anoDetectado se estiver null e o ano-calendário foi extraído
                                if (document.getAnoDetectado() == null && incomeTaxInfo.getAnoCalendario() != null) {
                                    try {
                                        Integer anoCalendario = Integer.parseInt(incomeTaxInfo.getAnoCalendario());
                                        document.setAnoDetectado(anoCalendario);
                                        log.info("Ano detectado atualizado para: {}", anoCalendario);
                                    } catch (NumberFormatException e) {
                                        log.warn("Não foi possível converter ano-calendário para Integer: {}",
                                                incomeTaxInfo.getAnoCalendario());
                                    }
                                }

                                // Para documentos de IR, mesesDetectados não faz sentido (não há meses
                                // específicos)
                                // Deixamos vazio, mas garantimos que o ano está preenchido
                                if (document.getMesesDetectados().isEmpty() && document.getAnoDetectado() != null) {
                                    log.info("Ano-calendário: {} (mesesDetectados não aplicável para IR)",
                                            document.getAnoDetectado());
                                }

                                return documentRepository.save(document)
                                        .thenReturn(count);
                            });
    }

    /**
     * Cria uma PayrollEntry para declaração de IR.
     */
    private PayrollEntry createEntry(String tenantId, String documentoId, String rubricaCodigo,
            String rubricaDescricao, java.math.BigDecimal valor, String referencia) {
        return PayrollEntry.builder()
                .tenantId(tenantId)
                .documentoId(documentoId)
                .rubricaCodigo(rubricaCodigo)
                .rubricaDescricao(rubricaDescricao)
                .referencia(referencia)
                .valor(valor)
                .origem("INCOME_TAX")
                .pagina(1)
                .build();
    }

    /**
     * Após validação do regex falhar, tenta Gemini mas NÃO descarta o regex se a IA
     * retornar vazio, erro ou score pior — evita meses zerados na planilha (ex.: FUNCEF 4534).
     */
    private Mono<PageResult> processPageWithGeminiKeepingRegexFallback(
            PayrollDocument document,
            byte[] pdfBytes,
            int pageNumber,
            PageResult regexFallback,
            double regexScore,
            BigDecimal bruto,
            BigDecimal descontos,
            BigDecimal liquido,
            String cpf) {

        return processPageWithGemini(document, pdfBytes, pageNumber)
                .map(geminiResult -> chooseBetterOrKeepRegex(
                        regexFallback, regexScore, geminiResult, pageNumber,
                        bruto, descontos, liquido, cpf, document))
                .onErrorResume(error -> {
                    log.warn(
                            "\u26A0\uFE0F Gemini falhou na página {} após validação regex — mantendo {} rubricas do parser: {}",
                            pageNumber, regexFallback.getEntries().size(), error.getMessage());
                    addWarnEvent(document, pageNumber, ProcessingEventType.GEMINI_EXTRACTION_FAILED,
                            String.format(
                                    "Gemini falhou na página %d. Mantendo extração por regex (%d rubricas).",
                                    pageNumber, regexFallback.getEntries().size()),
                            Map.of("rubricasCount", regexFallback.getEntries().size(),
                                    "errorMessage", error.getMessage() != null ? error.getMessage() : "unknown"));
                    return Mono.just(regexFallback);
                });
    }

    private PageResult chooseBetterOrKeepRegex(
            PageResult regexFallback,
            double regexScore,
            PageResult geminiResult,
            int pageNumber,
            BigDecimal bruto,
            BigDecimal descontos,
            BigDecimal liquido,
            String cpf,
            PayrollDocument document) {

        if (geminiResult == null || geminiResult.getEntries() == null || geminiResult.getEntries().isEmpty()) {
            log.warn(
                    "\u26A0\uFE0F Gemini retornou 0 rubricas na página {} — mantendo regex ({} rubricas, score={})",
                    pageNumber, regexFallback.getEntries().size(), String.format("%.2f", regexScore));
            addWarnEvent(document, pageNumber, ProcessingEventType.GEMINI_EXTRACTION_COMPLETED,
                    String.format(
                            "Gemini vazio na página %d. Mantendo extração por regex (%d rubricas).",
                            pageNumber, regexFallback.getEntries().size()),
                    Map.of("rubricasCount", regexFallback.getEntries().size(),
                            "regexScore", regexScore));
            return regexFallback;
        }

        ValidationResult geminiValidation = validationService.validatePayrollExtraction(
                geminiResult.getEntries(),
                bruto,
                descontos,
                liquido,
                cpf,
                null);
        double geminiScore = geminiValidation.confidenceScore();

        if (geminiScore < regexScore) {
            log.warn(
                    "\u26A0\uFE0F Gemini score {} < regex score {} na página {} — mantendo regex ({} rubricas)",
                    String.format("%.2f", geminiScore), String.format("%.2f", regexScore),
                    pageNumber, regexFallback.getEntries().size());
            addWarnEvent(document, pageNumber, ProcessingEventType.VALIDATION_FAILED,
                    String.format(
                            "Gemini score (%.2f) pior que regex (%.2f) na página %d. Mantendo extração por regex.",
                            geminiScore, regexScore, pageNumber),
                    Map.of("geminiScore", geminiScore, "regexScore", regexScore,
                            "regexRubricas", regexFallback.getEntries().size(),
                            "geminiRubricas", geminiResult.getEntries().size()));
            return regexFallback;
        }

        log.info(
                "\u2705 Gemini preferido na página {} (score {} >= regex {}). Rubricas: {}",
                pageNumber, String.format("%.2f", geminiScore), String.format("%.2f", regexScore),
                geminiResult.getEntries().size());
        return geminiResult;
    }

    private Mono<PageResult> processPageWithGemini(PayrollDocument document, byte[] pdfBytes, int pageNumber) {
        if (!aiPdfExtractionService.isEnabled()) {
            log.warn("\u26A0\uFE0F Gemini AI desabilitado. Página {} será ignorada.", pageNumber);
            return Mono.just(new PageResult(new ArrayList<>(), pageNumber));
        }

        String modelName = aiPdfExtractionService.getPrimaryModelName();
        log.info("\uD83E\uDD16 Usando Gemini AI [{}] para extração ESTRUTURADA (JSON) da página {}...", modelName, pageNumber);
        long geminiStart = System.currentTimeMillis();

        addInfoEvent(document, pageNumber, ProcessingEventType.GEMINI_EXTRACTION_STARTED,
                String.format("Extração via Gemini AI [%s] iniciada. Aguardando resposta da IA...", modelName),
                Map.of("model", modelName));

        // Salvar progresso intermediário ANTES de iniciar a extração com Gemini
        return saveIntermediateProgress(document)
                .then(aiPdfExtractionService.extractPayrollData(pdfBytes, pageNumber))
                .flatMap(jsonResponse -> {
                    long geminiElapsed = System.currentTimeMillis() - geminiStart;

                    if (jsonResponse == null || jsonResponse.trim().isEmpty()) {
                        log.warn("\u26A0\uFE0F Gemini não retornou dados da página {}", pageNumber);
                        addWarnEvent(document, pageNumber, ProcessingEventType.GEMINI_EXTRACTION_COMPLETED,
                                String.format("Gemini não retornou dados (%dms).", geminiElapsed),
                                Map.of("processingTimeMs", geminiElapsed, "rubricasCount", 0));
                        return Mono.just(new PageResult(new ArrayList<>(), pageNumber));
                    }

                    log.info("\u2705 Gemini retornou {} chars de JSON estruturado da página {}",
                            jsonResponse.length(), pageNumber);

                    // Parsear JSON do Gemini em entries
                    String origem = determinePageOrigin(document, pageNumber);
                    GeminiResponseParser.ParsedPayrollData parsedData =
                            GeminiResponseParser.parsePayrollResponse(
                                    jsonResponse,
                                    document.getId(),
                                    document.getTenantId(),
                                    origem,
                                    pageNumber);

                    if (parsedData == null || parsedData.getEntries().isEmpty()) {
                        log.warn("\u26A0\uFE0F Gemini JSON não contém rubricas válidas na página {}", pageNumber);
                        addWarnEvent(document, pageNumber, ProcessingEventType.GEMINI_EXTRACTION_COMPLETED,
                                String.format("Gemini retornou JSON mas sem rubricas válidas (%dms).", geminiElapsed),
                                Map.of("processingTimeMs", geminiElapsed, "rubricasCount", 0,
                                        "responseLength", jsonResponse.length()));
                        return Mono.just(new PageResult(new ArrayList<>(), pageNumber));
                    }

                    int rubricasCount = parsedData.getEntries().size();

                    // Dados reais extraídos pela IA — visíveis para auditoria
                    Map<String, Object> extractedDetails = new HashMap<>();
                    extractedDetails.put("model", modelName);
                    extractedDetails.put("processingTimeMs", geminiElapsed);
                    extractedDetails.put("rubricasCount", rubricasCount);
                    extractedDetails.put("responseLength", jsonResponse.length());
                    if (parsedData.getNome() != null) extractedDetails.put("nome", parsedData.getNome());
                    if (parsedData.getCpf() != null) extractedDetails.put("cpf", parsedData.getCpf());
                    if (parsedData.getMatricula() != null) extractedDetails.put("matricula", parsedData.getMatricula());
                    if (parsedData.getCompetencia() != null) extractedDetails.put("competencia", parsedData.getCompetencia());
                    if (parsedData.getSalarioBruto() != null) extractedDetails.put("salarioBruto", parsedData.getSalarioBruto());
                    if (parsedData.getTotalDescontos() != null) extractedDetails.put("totalDescontos", parsedData.getTotalDescontos());
                    if (parsedData.getSalarioLiquido() != null) extractedDetails.put("salarioLiquido", parsedData.getSalarioLiquido());

                    // Salvar TODAS as rubricas extraídas para histórico/auditoria
                    List<Map<String, Object>> rubricasList = parsedData.getEntries().stream()
                            .map(entry -> {
                                Map<String, Object> r = new HashMap<>();
                                r.put("codigo", entry.getRubricaCodigo());
                                if (entry.getRubricaDescricao() != null) r.put("descricao", entry.getRubricaDescricao());
                                if (entry.getValor() != null) r.put("valor", entry.getValor());
                                if (entry.getReferencia() != null) r.put("referencia", entry.getReferencia());
                                return r;
                            })
                            .collect(java.util.stream.Collectors.toList());
                    extractedDetails.put("rubricas", rubricasList);

                    String extractedSummary = String.format(
                            "Gemini [%s] extraiu %d rubricas em %dms. nome=%s, cpf=%s, competencia=%s, bruto=%s, descontos=%s, líquido=%s",
                            modelName, rubricasCount, geminiElapsed,
                            parsedData.getNome(), parsedData.getCpf(), parsedData.getCompetencia(),
                            parsedData.getSalarioBruto(), parsedData.getTotalDescontos(), parsedData.getSalarioLiquido());

                    addInfoEvent(document, pageNumber, ProcessingEventType.GEMINI_EXTRACTION_COMPLETED,
                            extractedSummary, extractedDetails);

                    // Validação Fase 2: verificar consistência dos dados extraídos
                    ValidationResult validation = validationService.validatePayrollExtraction(
                            parsedData.getEntries(),
                            parsedData.getSalarioBruto(),
                            parsedData.getTotalDescontos(),
                            parsedData.getSalarioLiquido(),
                            parsedData.getCpf(),
                            parsedData.getCompetencia()
                    );

                    double score = validation.confidenceScore();
                    String scoreStr = String.format("%.2f", score);

                    log.info("\uD83D\uDCCA Página {} (Gemini JSON) - {} rubricas extraídas, score={}, recommendation={}",
                            pageNumber, parsedData.getEntries().size(),
                            scoreStr, validation.recommendation());

                    if (!validation.isValid()) {
                        List<String> issueMessages = new ArrayList<>();
                        List<Map<String, Object>> issueDetails = new ArrayList<>();
                        for (ValidationIssue issue : validation.issues()) {
                            log.warn("  \u26A0\uFE0F Validação: [{}] {} \u2014 esperado={}, encontrado={}",
                                    issue.type(), issue.message(),
                                    issue.expected(), issue.found());
                            issueMessages.add(issue.type() + ": " + issue.message());
                            Map<String, Object> issueMap = new HashMap<>();
                            issueMap.put("type", issue.type());
                            issueMap.put("message", issue.message());
                            if (issue.expected() != null) issueMap.put("expected", issue.expected());
                            if (issue.found() != null) issueMap.put("found", issue.found());
                            issueDetails.add(issueMap);
                        }

                        Map<String, Object> valDetails = new HashMap<>();
                        valDetails.put("score", score);
                        valDetails.put("recommendation", validation.recommendation());
                        valDetails.put("issues", issueDetails);
                        valDetails.put("rubricasCount", rubricasCount);
                        if (parsedData.getSalarioBruto() != null) valDetails.put("salarioBruto", parsedData.getSalarioBruto());
                        if (parsedData.getTotalDescontos() != null) valDetails.put("totalDescontos", parsedData.getTotalDescontos());
                        if (parsedData.getSalarioLiquido() != null) valDetails.put("salarioLiquido", parsedData.getSalarioLiquido());

                        if (validation.isValid()) {
                            addInfoEvent(document, pageNumber, ProcessingEventType.VALIDATION_PASSED,
                                    String.format("Validação aprovada (score %s). %d issues menores.",
                                            scoreStr, issueMessages.size()),
                                    valDetails);
                        } else {
                            addWarnEvent(document, pageNumber, ProcessingEventType.VALIDATION_FAILED,
                                    String.format("Validação reprovada (score %s). %d issues: %s",
                                            scoreStr, issueMessages.size(), String.join("; ", issueMessages)),
                                    valDetails);
                        }
                    } else {
                        addInfoEvent(document, pageNumber, ProcessingEventType.VALIDATION_PASSED,
                                String.format("Validação aprovada (score %s). Sem issues.", scoreStr),
                                Map.of("score", score, "recommendation", validation.recommendation(),
                                        "rubricasCount", rubricasCount));
                    }

                    // Fase 3: Cross-Validation — se score < 0.85, executar 2ª extração
                    if (!validation.isValid()) {
                        log.info("\uD83D\uDD04 Score {} < 0.85 \u2014 Acionando CROSS-VALIDATION (Fase 3) na página {}...",
                                scoreStr, pageNumber);

                        addInfoEvent(document, pageNumber, ProcessingEventType.CROSS_VALIDATION_STARTED,
                                String.format("Cross-validation iniciada (score %s < 0.85).", scoreStr));

                        // Salvar progresso intermediário ANTES de iniciar a cross-validation
                        return saveIntermediateProgress(document)
                                .then(crossValidationService.crossValidate(
                                        pdfBytes, pageNumber,
                                        parsedData.getEntries(),
                                        jsonResponse,
                                        document.getId(),
                                        document.getTenantId(),
                                        origem
                                ))
                                .flatMap(crossResult -> {
                                    log.info("\uD83D\uDCCA Cross-validation página {}: score={}, matched={}/{}, revisão={}",
                                            pageNumber,
                                            String.format("%.2f", crossResult.confidenceScore()),
                                            crossResult.matchedFields(),
                                            crossResult.totalFields(),
                                            crossResult.requiresManualReview());

                                    addInfoEvent(document, pageNumber, ProcessingEventType.CROSS_VALIDATION_COMPLETED,
                                            String.format("Cross-validation concluída. %d/%d campos coincidem (%.0f%%). Revisão manual: %s.",
                                                    crossResult.matchedFields(), crossResult.totalFields(),
                                                    crossResult.confidenceScore() * 100,
                                                    crossResult.requiresManualReview() ? "sim" : "não"),
                                            Map.of("score", crossResult.confidenceScore(),
                                                    "matchedFields", crossResult.matchedFields(),
                                                    "totalFields", crossResult.totalFields(),
                                                    "requiresManualReview", crossResult.requiresManualReview(),
                                                    "consolidatedEntries", crossResult.consolidatedEntries().size()));

                                    // Fase 4: Se cross-validation indica revisão manual, escalar para Gemini Pro
                                    if (crossResult.requiresManualReview()) {
                                        log.info("\u2B06\uFE0F ESCALA\u00C7\u00C3O PARA GEMINI PRO (Fase 4) \u2014 Página {} com campos críticos divergentes",
                                                pageNumber);

                                        String proModelName = aiPdfExtractionService.getFallbackModelName();
                                        addWarnEvent(document, pageNumber, ProcessingEventType.ESCALATION_TO_PRO,
                                                String.format("Escalação para Gemini Pro [%s] iniciada. Campos críticos divergentes.", proModelName),
                                                Map.of("reason", "Campos críticos divergentes", "model", proModelName));

                                        long proStart = System.currentTimeMillis();
                                        // Salvar progresso intermediário ANTES de escalar para o Gemini Pro
                                        return saveIntermediateProgress(document)
                                                .then(aiPdfExtractionService.extractPayrollDataWithFallback(pdfBytes, pageNumber))
                                                .map(proJsonResponse -> {
                                                    long proElapsed = System.currentTimeMillis() - proStart;

                                                    if (proJsonResponse == null || proJsonResponse.trim().isEmpty()) {
                                                        log.warn("\u26A0\uFE0F Gemini Pro não retornou dados da página {}. Usando resultado da cross-validation.",
                                                                pageNumber);
                                                        addWarnEvent(document, pageNumber, ProcessingEventType.ESCALATION_FAILED,
                                                                String.format("Gemini Pro não retornou dados (%dms). Usando cross-validation.", proElapsed),
                                                                Map.of("processingTimeMs", proElapsed));
                                                        return new PageResult(crossResult.consolidatedEntries(), pageNumber);
                                                    }

                                                    log.info("\u2705 Gemini Pro retornou {} chars de JSON da página {}",
                                                            proJsonResponse.length(), pageNumber);

                                                    GeminiResponseParser.ParsedPayrollData proData =
                                                            GeminiResponseParser.parsePayrollResponse(
                                                                    proJsonResponse,
                                                                    document.getId(),
                                                                    document.getTenantId(),
                                                                    origem,
                                                                    pageNumber);

                                                    if (proData != null && !proData.getEntries().isEmpty()) {
                                                        log.info("\uD83D\uDCCA Gemini Pro página {}: {} rubricas extraídas (substituindo resultado da cross-validation)",
                                                                pageNumber, proData.getEntries().size());

                                                        Map<String, Object> proDetails = new HashMap<>();
                                                        proDetails.put("processingTimeMs", proElapsed);
                                                        proDetails.put("rubricasCount", proData.getEntries().size());
                                                        proDetails.put("model", "gemini-pro");
                                                        if (proData.getNome() != null) proDetails.put("nome", proData.getNome());
                                                        if (proData.getCpf() != null) proDetails.put("cpf", proData.getCpf());
                                                        if (proData.getCompetencia() != null) proDetails.put("competencia", proData.getCompetencia());
                                                        if (proData.getSalarioBruto() != null) proDetails.put("salarioBruto", proData.getSalarioBruto());
                                                        if (proData.getTotalDescontos() != null) proDetails.put("totalDescontos", proData.getTotalDescontos());
                                                        if (proData.getSalarioLiquido() != null) proDetails.put("salarioLiquido", proData.getSalarioLiquido());

                                                        // Salvar TODAS as rubricas extraídas pelo Pro para histórico/auditoria
                                                        List<Map<String, Object>> proRubricasList = proData.getEntries().stream()
                                                                .map(entry -> {
                                                                    Map<String, Object> r = new HashMap<>();
                                                                    r.put("codigo", entry.getRubricaCodigo());
                                                                    if (entry.getRubricaDescricao() != null) r.put("descricao", entry.getRubricaDescricao());
                                                                    if (entry.getValor() != null) r.put("valor", entry.getValor());
                                                                    if (entry.getReferencia() != null) r.put("referencia", entry.getReferencia());
                                                                    return r;
                                                                })
                                                                .collect(java.util.stream.Collectors.toList());
                                                        proDetails.put("rubricas", proRubricasList);

                                                        addInfoEvent(document, pageNumber, ProcessingEventType.ESCALATION_COMPLETED,
                                                                String.format("Gemini Pro extraiu %d rubricas em %dms. nome=%s, competencia=%s, bruto=%s, descontos=%s, líquido=%s",
                                                                        proData.getEntries().size(), proElapsed,
                                                                        proData.getNome(), proData.getCompetencia(),
                                                                        proData.getSalarioBruto(), proData.getTotalDescontos(), proData.getSalarioLiquido()),
                                                                proDetails);
                                                        return new PageResult(proData.getEntries(), pageNumber);
                                                    }

                                                    log.warn("\u26A0\uFE0F Gemini Pro não extraiu rubricas da página {}. Usando cross-validation.",
                                                            pageNumber);
                                                    addWarnEvent(document, pageNumber, ProcessingEventType.ESCALATION_FAILED,
                                                            String.format("Gemini Pro retornou JSON mas sem rubricas (%dms). Usando cross-validation.", proElapsed),
                                                            Map.of("processingTimeMs", proElapsed));
                                                    return new PageResult(crossResult.consolidatedEntries(), pageNumber);
                                                })
                                                .onErrorResume(proError -> {
                                                    long proElapsed = System.currentTimeMillis() - proStart;
                                                    log.error("\u274C Erro ao escalar para Gemini Pro na página {}: {}. Usando cross-validation.",
                                                            pageNumber, proError.getMessage());
                                                    addErrorEvent(document, pageNumber, ProcessingEventType.ESCALATION_FAILED,
                                                            String.format("Erro no Gemini Pro (%dms): %s. Usando cross-validation.",
                                                                    proElapsed, proError.getMessage()),
                                                            Map.of("processingTimeMs", proElapsed,
                                                                    "errorMessage", proError.getMessage()));
                                                    return Mono.just(new PageResult(crossResult.consolidatedEntries(), pageNumber));
                                                });
                                    }

                                    // Cross-validation OK — usar entries consolidadas
                                    return Mono.just(new PageResult(crossResult.consolidatedEntries(), pageNumber));
                                });
                    }

                    // Score >= 0.85 — dados confiáveis, usar direto
                    return Mono.just(new PageResult(parsedData.getEntries(), pageNumber));
                })
                .onErrorResume(error -> {
                    long geminiElapsed = System.currentTimeMillis() - geminiStart;
                    log.error("\u274C Erro ao usar Gemini [{}] na página {}: {}. Tentando extração de texto...",
                            modelName, pageNumber, error.getMessage());

                    addErrorEvent(document, pageNumber, ProcessingEventType.GEMINI_EXTRACTION_FAILED,
                            String.format("Erro no Gemini [%s] (%dms): %s. Tentando fallback.",
                                    modelName, geminiElapsed, error.getMessage()),
                            Map.of("model", modelName, "processingTimeMs", geminiElapsed,
                                    "errorMessage", error.getMessage()));

                    // Fallback: tentar extração de texto cru como antes
                    return aiPdfExtractionService.extractTextFromScannedPage(pdfBytes, pageNumber)
                            .map(extractedText -> {
                                if (extractedText != null && !extractedText.trim().isEmpty()) {
                                    log.info("\u2705 Fallback: Gemini extraiu {} caracteres (texto) da página {}",
                                            extractedText.length(), pageNumber);
                                    return extractedText;
                                }
                                return "";
                            })
                            .flatMap(text -> processPageTextWithParser(document, text, pageNumber))
                            .onErrorResume(err -> {
                                log.error("\u274C Fallback também falhou na página {}: {}", pageNumber, err.getMessage());
                                return Mono.just(new PageResult(new ArrayList<>(), pageNumber));
                            });
                });
    }

    private static String extractString(String text, Pattern pattern) {
        if (text == null || pattern == null) {
            return null;
        }
        Matcher matcher = pattern.matcher(text);
        if (matcher.find()) {
            return matcher.group(1);
        }
        return null;
    }

    private static BigDecimal extractDecimal(String text, Pattern pattern) {
        String valStr = extractString(text, pattern);
        if (valStr == null) {
            return null;
        }
        String cleanVal = valStr.replace(".", "").replace(",", ".");
        try {
            return new BigDecimal(cleanVal.trim());
        } catch (NumberFormatException e) {
            log.warn("Falha ao converter valor extraído '{}' para BigDecimal: {}", valStr, e.getMessage());
            return null;
        }
    }
}

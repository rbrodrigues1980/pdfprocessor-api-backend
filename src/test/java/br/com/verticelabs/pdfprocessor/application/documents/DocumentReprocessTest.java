package br.com.verticelabs.pdfprocessor.application.documents;

import br.com.verticelabs.pdfprocessor.domain.model.DocumentStatus;
import br.com.verticelabs.pdfprocessor.domain.model.DocumentType;
import br.com.verticelabs.pdfprocessor.domain.model.PayrollDocument;
import br.com.verticelabs.pdfprocessor.domain.repository.PayrollDocumentRepository;
import br.com.verticelabs.pdfprocessor.domain.repository.PayrollEntryRepository;
import br.com.verticelabs.pdfprocessor.domain.service.AiPdfExtractionService;
import br.com.verticelabs.pdfprocessor.domain.service.CrossValidationService;
import br.com.verticelabs.pdfprocessor.domain.service.ExtractionValidationService;
import br.com.verticelabs.pdfprocessor.domain.service.GridFsService;
import br.com.verticelabs.pdfprocessor.domain.service.ITextIncomeTaxService;
import br.com.verticelabs.pdfprocessor.domain.service.MonthYearDetectionService;
import br.com.verticelabs.pdfprocessor.domain.service.PdfService;
import br.com.verticelabs.pdfprocessor.application.incometax.IrpfDeclaracaoDataMapper;
import br.com.verticelabs.pdfprocessor.infrastructure.pdf.InformeRendimentosFuncefExtractor;
import br.com.verticelabs.pdfprocessor.infrastructure.pdf.PdfLineParser;
import br.com.verticelabs.pdfprocessor.infrastructure.pdf.PdfNormalizer;
import br.com.verticelabs.pdfprocessor.infrastructure.pdf.RubricaValidator;
import br.com.verticelabs.pdfprocessor.infrastructure.pdf.SabesprevFichaFinanceiraParser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("Reprocess de documento já salvo")
class DocumentReprocessTest {

    @Mock private PayrollDocumentRepository documentRepository;
    @Mock private PayrollEntryRepository entryRepository;
    @Mock private GridFsService gridFsService;
    @Mock private PdfService pdfService;
    @Mock private AiPdfExtractionService aiPdfExtractionService;
    @Mock private ExtractionValidationService validationService;
    @Mock private CrossValidationService crossValidationService;
    @Mock private MonthYearDetectionService monthYearDetectionService;
    @Mock private ITextIncomeTaxService iTextIncomeTaxService;
    @Mock private PdfLineParser lineParser;
    @Mock private SabesprevFichaFinanceiraParser sabesprevFichaFinanceiraParser;
    @Mock private PdfNormalizer normalizer;
    @Mock private RubricaValidator rubricaValidator;
    @Mock private IrpfDeclaracaoDataMapper irpfDeclaracaoDataMapper;
    @Mock private InformeRendimentosFuncefExtractor informeRendimentosFuncefExtractor;
    @Mock private DocumentUploadPreparationService documentUploadPreparationService;

    private DocumentProcessUseCase useCase;

    @BeforeEach
    void setUp() {
        useCase = new DocumentProcessUseCase(
                documentRepository,
                entryRepository,
                gridFsService,
                pdfService,
                aiPdfExtractionService,
                validationService,
                crossValidationService,
                monthYearDetectionService,
                iTextIncomeTaxService,
                lineParser,
                sabesprevFichaFinanceiraParser,
                normalizer,
                rubricaValidator,
                irpfDeclaracaoDataMapper,
                informeRendimentosFuncefExtractor,
                documentUploadPreparationService);
    }

    @Test
    @DisplayName("PROCESSED: limpa entries, volta a PENDING e inicia PROCESSING")
    void reprocessAceitaProcessed() {
        PayrollDocument doc = PayrollDocument.builder()
                .id("doc-1")
                .tenantId("t1")
                .tipo(DocumentType.INCOME_TAX)
                .status(DocumentStatus.PROCESSED)
                .originalFileId("gridfs-1")
                .build();

        when(documentRepository.findById("doc-1")).thenReturn(Mono.just(doc));
        when(entryRepository.deleteByDocumentoId("doc-1")).thenReturn(Mono.empty());
        when(documentRepository.save(any(PayrollDocument.class))).thenAnswer(inv -> {
            PayrollDocument d = inv.getArgument(0);
            return Mono.just(d);
        });
        // Async pipeline falha sem GridFS — ok; assertamos só o kickoff do reprocess.
        when(gridFsService.retrieveFile(anyString()))
                .thenReturn(Mono.error(new RuntimeException("stop-async")));

        StepVerifier.create(useCase.reprocessDocument("doc-1"))
                .assertNext(resp -> {
                    assertEquals("doc-1", resp.getDocumentId());
                    assertEquals(DocumentStatus.PROCESSING, resp.getStatus());
                })
                .verifyComplete();

        verify(entryRepository).deleteByDocumentoId("doc-1");
        verify(documentRepository, atLeastOnce()).save(any(PayrollDocument.class));
    }

    @Test
    @DisplayName("PENDING em andamento não pode ser reprocessado")
    void reprocessRejeitaPending() {
        PayrollDocument doc = PayrollDocument.builder()
                .id("doc-2")
                .status(DocumentStatus.PENDING)
                .originalFileId("gridfs-1")
                .build();
        when(documentRepository.findById("doc-2")).thenReturn(Mono.just(doc));

        StepVerifier.create(useCase.reprocessDocument("doc-2"))
                .expectErrorMatches(ex -> ex instanceof IllegalStateException
                        && ex.getMessage().contains("PENDING"))
                .verify();
    }
}

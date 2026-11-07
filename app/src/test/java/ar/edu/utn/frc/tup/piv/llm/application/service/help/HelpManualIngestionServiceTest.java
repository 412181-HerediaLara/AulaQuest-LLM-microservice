package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpManualChunkRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpManualRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.EmbeddingInvocationService;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudience;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpBlockType;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManual;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManualChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManualStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManualConflictException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpPdfExtractionException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpPdfTooLargeException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpPdfValidationException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpScope;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;

class HelpManualIngestionServiceTest {

  private HelpManualRepositoryPort manualRepository;
  private HelpManualChunkRepositoryPort chunkRepository;
  private HelpPdfExtractor pdfExtractor;
  private HelpManualParser manualParser;
  private EmbeddingInvocationService embeddingService;
  private PlatformTransactionManager transactionManager;
  private HelpManualIngestionService ingestionService;

  private final UUID userId = UUID.randomUUID();

  @BeforeEach
  void setUp() {
    manualRepository = mock(HelpManualRepositoryPort.class);
    chunkRepository = mock(HelpManualChunkRepositoryPort.class);
    pdfExtractor = mock(HelpPdfExtractor.class);
    manualParser = mock(HelpManualParser.class);
    embeddingService = mock(EmbeddingInvocationService.class);
    transactionManager = mock(PlatformTransactionManager.class);
    when(transactionManager.getTransaction(any())).thenReturn(mock(TransactionStatus.class));

    ingestionService = new HelpManualIngestionService(
        manualRepository,
        chunkRepository,
        pdfExtractor,
        manualParser,
        embeddingService,
        transactionManager);
  }

  @Test
  void ingestSuccessfullyIngestsExtractsEmbedsAndActivatesManual() {
    byte[] pdfBytes = "%PDF-1.4 dummy content".getBytes();
    String fileName = "manual_estudiantes.pdf";
    HelpAudience audience = HelpAudience.STUDENT;

    var pages = List.of(new HelpExtractedPage(1, "Texto extraído de la página 1"));
    when(pdfExtractor.extractPages(pdfBytes)).thenReturn(pages);
    when(manualRepository.nextVersion(audience, null)).thenReturn(1);

    when(manualParser.parse(pages)).thenReturn(List.of(new HelpParsedFeature(12, "Monitoreo", "12.1", "Consultar el resumen", 1,
        Map.of(HelpBlockType.PROCEDIMIENTO, "1. Entrá a «Resumen»."))));

    float[] dummyVector = new float[] {0.1f, 0.2f};
    when(embeddingService.embedBatch(anyList(), any(Duration.class)))
        .thenReturn(List.of(new EmbeddingResult(dummyVector, "fake-provider", "fake-model")));

    HelpManual savedActive = new HelpManual(
        UUID.randomUUID(), HelpScope.PLATFORM, null, audience, 1,
        HelpManualStatus.ACTIVE, fileName, pdfBytes.length, 1, 1, pdfBytes, null, userId, Instant.now(), Instant.now());
    when(manualRepository.findById(any(UUID.class))).thenReturn(Optional.of(savedActive));

    HelpManual result = ingestionService.ingest(
        pdfBytes, fileName, new HelpManualTarget(audience, HelpScope.PLATFORM, null), userId);

    assertThat(result).isNotNull();
    assertThat(result.status()).isEqualTo(HelpManualStatus.ACTIVE);
    assertThat(result.audience()).isEqualTo(HelpAudience.STUDENT);

    verify(manualRepository).save(any(HelpManual.class));
    verify(chunkRepository).saveAll(anyList());
    verify(manualRepository).retireActive(audience, null);
    verify(manualRepository).updateStatus(any(UUID.class), eq(HelpManualStatus.ACTIVE), isNull(), any(Instant.class));
    verify(manualRepository).updateCounts(any(UUID.class), eq(1), eq(1));
  }

  @Test
  void ingestRejectsEmptyBytesOrOversizedBytes() {
    assertThatThrownBy(() -> ingestionService.ingest(
        null, "manual.pdf", new HelpManualTarget(HelpAudience.STUDENT, HelpScope.PLATFORM, null), userId))
        .isInstanceOf(HelpPdfValidationException.class);

    assertThatThrownBy(() -> ingestionService.ingest(
        new byte[0], "manual.pdf", new HelpManualTarget(HelpAudience.STUDENT, HelpScope.PLATFORM, null), userId))
        .isInstanceOf(HelpPdfValidationException.class);
  }

  @Test
  void ingestMarksAsFailedWhenNoChunksGenerated() {
    byte[] pdfBytes = "%PDF-1.4 dummy content".getBytes();
    when(pdfExtractor.extractPages(pdfBytes)).thenReturn(List.of(new HelpExtractedPage(1, "   ")));
    when(manualRepository.nextVersion(any(), any())).thenReturn(1);
    when(manualParser.parse(any())).thenReturn(List.of());

    assertThatThrownBy(() -> ingestionService.ingest(
        pdfBytes, "manual.pdf", new HelpManualTarget(HelpAudience.STUDENT, HelpScope.PLATFORM, null), userId))
        .isInstanceOf(HelpPdfExtractionException.class)
        .hasMessageContaining("estructura esperada");

    verify(manualRepository).updateStatus(any(UUID.class), eq(HelpManualStatus.FAILED), anyString(), isNull());
  }

  @Test
  void ingestMarksAsFailedAndRethrowsWhenEmbeddingFails() {
    byte[] pdfBytes = "%PDF-1.4 dummy content".getBytes();
    var pages = List.of(new HelpExtractedPage(1, "Texto válido"));
    when(pdfExtractor.extractPages(pdfBytes)).thenReturn(pages);
    when(manualRepository.nextVersion(any(), any())).thenReturn(1);

    when(manualParser.parse(pages)).thenReturn(List.of(new HelpParsedFeature(12, "Monitoreo", "12.1", "Consultar el resumen", 1,
        Map.of(HelpBlockType.PROCEDIMIENTO, "1. Entrá a «Resumen»."))));

    when(embeddingService.embedBatch(anyList(), any(Duration.class)))
        .thenThrow(new RuntimeException("AI Gateway timeout"));

    assertThatThrownBy(() -> ingestionService.ingest(
        pdfBytes, "manual.pdf", new HelpManualTarget(HelpAudience.STUDENT, HelpScope.PLATFORM, null), userId))
        .isInstanceOf(RuntimeException.class)
        .hasMessageContaining("AI Gateway timeout");

    verify(manualRepository).updateStatus(
        any(UUID.class), eq(HelpManualStatus.FAILED), eq("Error generando embeddings: AI Gateway timeout"), isNull());
  }

  private static final byte[] PDF = "%PDF-1.4 dummy content".getBytes();

  private HelpManualTarget student() {
    return new HelpManualTarget(HelpAudience.STUDENT, HelpScope.PLATFORM, null);
  }

  private HelpParsedFeature feature() {
    return new HelpParsedFeature(12, "Monitoreo", "12.1", "Consultar el resumen", 1,
        Map.of(HelpBlockType.PROCEDIMIENTO, "1. Entrá a «Resumen»."));
  }

  @Test
  void oversizedPdfIsRejectedWith413Semantics() {
    byte[] huge = new byte[10 * 1024 * 1024 + 1];

    assertThatThrownBy(() -> ingestionService.ingest(huge, "grande.pdf", student(), userId))
        .isInstanceOf(HelpPdfTooLargeException.class)
        .hasMessageContaining("10 MB");
  }

  @Test
  void concurrentUploadLosingTheVersionNumberIsAConflict() {
    when(pdfExtractor.extractPages(PDF)).thenReturn(List.of(new HelpExtractedPage(1, "texto")));
    when(manualRepository.nextVersion(any(), any())).thenReturn(1);
    org.mockito.Mockito.doThrow(new DuplicateKeyException("uk")).when(manualRepository).save(any(HelpManual.class));

    assertThatThrownBy(() -> ingestionService.ingest(PDF, "m.pdf", student(), userId))
        .isInstanceOf(HelpManualConflictException.class);
  }

  @Test
  void concurrentActivationIsAConflictAndMarksTheNewVersionFailed() {
    var pages = List.of(new HelpExtractedPage(1, "texto"));
    when(pdfExtractor.extractPages(PDF)).thenReturn(pages);
    when(manualRepository.nextVersion(any(), any())).thenReturn(1);
    when(manualParser.parse(pages)).thenReturn(List.of(feature()));
    when(embeddingService.embedBatch(anyList(), any(Duration.class)))
        .thenReturn(List.of(new EmbeddingResult(new float[] {0.1f}, "p", "m")));
    org.mockito.Mockito.doThrow(new DuplicateKeyException("one-active")).when(chunkRepository).saveAll(anyList());

    assertThatThrownBy(() -> ingestionService.ingest(PDF, "m.pdf", student(), userId))
        .isInstanceOf(HelpManualConflictException.class);

    verify(manualRepository).updateStatus(any(UUID.class), eq(HelpManualStatus.FAILED), anyString(), isNull());
    verify(manualRepository, org.mockito.Mockito.never())
        .updateStatus(any(UUID.class), eq(HelpManualStatus.ACTIVE), any(), any());
  }

  @Test
  void parserFailureMarksTheManualFailedAndRethrows() {
    var pages = List.of(new HelpExtractedPage(1, "texto"));
    when(pdfExtractor.extractPages(PDF)).thenReturn(pages);
    when(manualRepository.nextVersion(any(), any())).thenReturn(1);
    when(manualParser.parse(pages)).thenThrow(new HelpPdfExtractionException("La funcionalidad 12.2 aparece más de una vez"));

    assertThatThrownBy(() -> ingestionService.ingest(PDF, "m.pdf", student(), userId))
        .isInstanceOf(HelpPdfExtractionException.class)
        .hasMessageContaining("12.2");

    verify(manualRepository).updateStatus(
        any(UUID.class), eq(HelpManualStatus.FAILED), eq("La funcionalidad 12.2 aparece más de una vez"), isNull());
  }

  @Test
  void aVeryLongFailureReasonIsTruncatedToWhatTheColumnAccepts() {
    var pages = List.of(new HelpExtractedPage(1, "texto"));
    when(pdfExtractor.extractPages(PDF)).thenReturn(pages);
    when(manualRepository.nextVersion(any(), any())).thenReturn(1);
    when(manualParser.parse(pages)).thenReturn(List.of(feature()));
    when(embeddingService.embedBatch(anyList(), any(Duration.class)))
        .thenThrow(new RuntimeException("x".repeat(2000)));

    assertThatThrownBy(() -> ingestionService.ingest(PDF, "m.pdf", student(), userId))
        .isInstanceOf(RuntimeException.class);

    org.mockito.ArgumentCaptor<String> reason = org.mockito.ArgumentCaptor.forClass(String.class);
    verify(manualRepository).updateStatus(any(UUID.class), eq(HelpManualStatus.FAILED), reason.capture(), isNull());
    assertThat(reason.getValue()).hasSize(500);
  }
}

package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpFeatureRoutePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpManualChunkRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpManualRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpStepImagePort;
import ar.edu.utn.frc.tup.piv.llm.application.service.FixedModelEmbeddingService;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudience;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpImageContent;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManual;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManualChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManualConflictException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManualStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpPdfTooLargeException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpPdfValidationException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpScope;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpSourceFormat;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpStepDetail;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.RejectedExecutionException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;

class HelpManualMarkdownIngestionTest {

  private static final long LIMIT = 26_214_400L;

  private HelpManualRepositoryPort manualRepository;
  private HelpManualChunkRepositoryPort chunkRepository;
  private HelpStepImagePort stepImagePort;
  private PlatformTransactionManager transactionManager;
  private FixedModelEmbeddingService embeddingService;
  private HelpManualIngestionService service;
  private final UUID userId = UUID.randomUUID();

  @BeforeEach
  void setUp() {
    manualRepository = mock(HelpManualRepositoryPort.class);
    chunkRepository = mock(HelpManualChunkRepositoryPort.class);
    stepImagePort = mock(HelpStepImagePort.class);
    embeddingService = mock(FixedModelEmbeddingService.class);
    when(embeddingService.embedBatch(anyList(), any(Duration.class))).thenAnswer(call ->
        ((List<?>) call.getArgument(0)).stream()
            .map(text -> new EmbeddingResult(new float[] {1f, 0f}, "p", "m")).toList());
    when(manualRepository.nextVersion(any(), any())).thenReturn(3);
    when(manualRepository.activateIfIndexing(any(UUID.class), any(Instant.class))).thenReturn(1);
    service = serviceWith(Runnable::run);
  }

  private HelpManualIngestionService serviceWith(java.util.concurrent.Executor executor) {
    transactionManager = mock(PlatformTransactionManager.class);
    when(transactionManager.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
    HelpManualLimits limits = new HelpManualLimits(LIMIT);
    HelpManualReader pdfReader = new HelpManualReader(
        mock(HelpPdfExtractor.class), mock(HelpManualParser.class), limits);
    HelpManualEmbedder embedder = new HelpManualEmbedder(embeddingService, manualRepository, 32, 15000L, 5000);
    return new HelpManualIngestionService(
        manualRepository, pdfReader, embedder,
        new HelpManualActivator(manualRepository,
            new HelpManualContentStore(chunkRepository, mock(HelpFeatureRoutePort.class)), transactionManager),
        executor,
        new HelpMarkdownIngestion(
            new HelpManualPackageReader(limits), new HelpMarkdownManualReader(), stepImagePort));
  }

  private HelpManualTarget student() {
    return new HelpManualTarget(HelpAudience.STUDENT, HelpScope.PLATFORM, null);
  }

  private byte[] canonicalZip() {
    return zip(HelpMarkdownFixture.canonicalPackage().markdown(),
        HelpMarkdownFixture.canonicalPackage().images());
  }

  private byte[] zip(String markdown, Map<String, byte[]> images) {
    Map<String, byte[]> entries = new LinkedHashMap<>();
    entries.put("manual.md", markdown.getBytes(StandardCharsets.UTF_8));
    entries.putAll(images);
    return HelpMarkdownFixture.zip(entries);
  }

  @Test
  void anEmptyZipIsRejectedAsAPackageWithoutManual() {
    byte[] emptyZip = HelpMarkdownFixture.zip(Map.of());

    assertThatThrownBy(() -> service.submit(emptyZip, "vacio.zip", student(), userId))
        .isInstanceOf(HelpPdfValidationException.class)
        .hasMessageContaining("Falta manual.md");
  }

  @Test
  void canonicalPackageIsRegisteredWithItsReportAndImagesAndActivated() {
    byte[] zip = canonicalZip();

    HelpManual accepted = service.submit(zip, "ManualTESTAlumno.zip", student(), userId);

    assertThat(accepted.status()).isEqualTo(HelpManualStatus.INDEXING);
    assertThat(accepted.sourceFormat()).isEqualTo(HelpSourceFormat.MARKDOWN);
    assertThat(accepted.pdfBytes()).isEmpty();
    assertThat(accepted.fileSizeBytes()).isEqualTo(zip.length);
    assertThat(accepted.report().publishedFeatures()).isEqualTo(49);
    assertThat(accepted.report().skippedFeatures()).isEqualTo(26);
    assertThat(accepted.report().imageCount()).isEqualTo(9);

    ArgumentCaptor<HelpManual> saved = ArgumentCaptor.forClass(HelpManual.class);
    verify(manualRepository).save(saved.capture());
    assertThat(saved.getValue().sourceFormat()).isEqualTo(HelpSourceFormat.MARKDOWN);
    assertThat(new String(saved.getValue().pdfBytes(), StandardCharsets.UTF_8))
        .isEqualTo(HelpMarkdownFixture.canonicalMarkdown());
    assertThat(saved.getValue().report()).isEqualTo(accepted.report());

    ArgumentCaptor<List<HelpImageContent>> images = ArgumentCaptor.forClass(List.class);
    ArgumentCaptor<List<HelpStepDetail>> details = ArgumentCaptor.forClass(List.class);
    verify(stepImagePort).saveAll(eq(accepted.id()), images.capture(), details.capture());
    assertThat(images.getValue()).hasSize(9);
    assertThat(details.getValue()).isNotEmpty();

    verify(manualRepository).deleteSuperseded(HelpAudience.STUDENT, null, accepted.id());
    verify(manualRepository).activateIfIndexing(eq(accepted.id()), any(Instant.class));
    ArgumentCaptor<List<HelpManualChunk>> chunks = ArgumentCaptor.forClass(List.class);
    verify(chunkRepository).saveAll(chunks.capture());
    assertThat(chunks.getValue()).isNotEmpty().allSatisfy(chunk -> assertThat(chunk.pageNumber()).isZero());
    verify(manualRepository).updateCounts(accepted.id(), 0, chunks.getValue().size());
  }

  @Test
  void aMissingImageStillActivatesAndTheReportSaysSo() {
    Map<String, byte[]> images = new LinkedHashMap<>(HelpMarkdownFixture.canonicalPackage().images());
    images.remove("img/003.webp");

    HelpManual accepted = service.submit(
        zip(HelpMarkdownFixture.canonicalMarkdown(), images), "m.zip", student(), userId);

    assertThat(accepted.report().entries()).anySatisfy(
        entry -> assertThat(entry.code()).isEqualTo("IMAGE_MISSING"));
    verify(manualRepository).activateIfIndexing(eq(accepted.id()), any(Instant.class));
  }

  @Test
  void aCoverForAnotherAudienceIsRejectedAndNothingIsRegistered() {
    HelpManualTarget gestor = new HelpManualTarget(HelpAudience.GESTOR, HelpScope.PLATFORM, null);

    assertThatThrownBy(() -> service.submit(canonicalZip(), "m.zip", gestor, userId))
        .isInstanceOf(HelpPdfValidationException.class)
        .hasMessageContaining("STUDENT").hasMessageContaining("GESTOR");
    verifyNothingRegistered();
  }

  @Test
  void aPackageWithoutValidFeaturesIsRejectedAndNothingIsRegistered() {
    byte[] zip = zip(HelpMarkdownFixture.COVER + "\n\nSolo texto\n", Map.of());

    assertThatThrownBy(() -> service.submit(zip, "m.zip", student(), userId))
        .isInstanceOf(HelpPdfValidationException.class);
    verifyNothingRegistered();
  }

  @Test
  void anUnreadablePackageIsRejectedAndNothingIsRegistered() {
    byte[] brokenZip = new byte[] {'P', 'K', 3, 4, 1, 2, 3};

    assertThatThrownBy(() -> service.submit(brokenZip, "m.zip", student(), userId))
        .isInstanceOf(HelpPdfValidationException.class);
    verifyNothingRegistered();
  }

  @Test
  void aPackageWithoutManualMdIsRejected() {
    byte[] zip = HelpMarkdownFixture.zipOf("otra.txt", new byte[] {1});

    assertThatThrownBy(() -> service.submit(zip, "m.zip", student(), userId))
        .isInstanceOf(HelpPdfValidationException.class);
    verifyNothingRegistered();
  }

  @Test
  void anOversizedPackageIsRejectedWith413SemanticsBeforeAnything() {
    byte[] big = new byte[(int) LIMIT + 1];
    big[0] = 'P';
    big[1] = 'K';
    big[2] = 3;
    big[3] = 4;

    assertThatThrownBy(() -> service.submit(big, "m.zip", student(), userId))
        .isInstanceOf(HelpPdfTooLargeException.class);
    verifyNothingRegistered();
  }

  @Test
  void anotherUploadInProgressIsAConflictBeforeOpeningThePackage() {
    when(manualRepository.existsIndexing(HelpAudience.STUDENT, null)).thenReturn(true);

    assertThatThrownBy(() -> service.submit(canonicalZip(), "m.zip", student(), userId))
        .isInstanceOf(HelpManualConflictException.class);
    verifyNothingRegistered();
  }

  @Test
  void aFailureSavingImagesRollsBackTheRegisteredManual() {
    doThrow(new IllegalStateException("db")).when(stepImagePort).saveAll(any(), anyList(), anyList());

    assertThatThrownBy(() -> service.submit(canonicalZip(), "m.zip", student(), userId))
        .isInstanceOf(IllegalStateException.class);

    // El alta y las imágenes comparten transacción: se revierte, sin borrado compensatorio.
    verify(transactionManager).rollback(any(TransactionStatus.class));
    verify(transactionManager, never()).commit(any(TransactionStatus.class));
    verify(manualRepository).save(any());
    verify(manualRepository, never()).deleteById(any(UUID.class));
    verify(manualRepository, never()).activateIfIndexing(any(UUID.class), any(Instant.class));
  }

  @Test
  void aSuccessfulUploadCommitsTheManualAndItsImagesTogether() {
    service.submit(canonicalZip(), "m.zip", student(), userId);

    InOrder order = inOrder(transactionManager, manualRepository, stepImagePort);
    order.verify(transactionManager).getTransaction(any());
    order.verify(manualRepository).save(any());
    order.verify(stepImagePort).saveAll(any(), anyList(), anyList());
    order.verify(transactionManager).commit(any(TransactionStatus.class));
  }

  @Test
  void aRejectedExecutionMarksTheManualAsFailed() {
    HelpManualIngestionService rejecting = serviceWith(task -> {
      throw new RejectedExecutionException("down");
    });

    assertThatThrownBy(() -> rejecting.submit(canonicalZip(), "m.zip", student(), userId))
        .isInstanceOf(RejectedExecutionException.class);
    verify(manualRepository).updateStatus(
        any(UUID.class), eq(HelpManualStatus.FAILED), any(String.class), isNull());
  }

  @Test
  void anEmbeddingFailureLeavesTheManualFailedWithAGenericReason() {
    when(embeddingService.embedBatch(anyList(), any(Duration.class))).thenThrow(new IllegalStateException("boom"));

    HelpManual accepted = service.submit(canonicalZip(), "m.zip", student(), userId);

    ArgumentCaptor<String> reason = ArgumentCaptor.forClass(String.class);
    verify(manualRepository).updateStatus(
        eq(accepted.id()), eq(HelpManualStatus.FAILED), reason.capture(), isNull());
    assertThat(reason.getValue()).contains(accepted.id().toString()).doesNotContain("boom");
  }

  @Test
  void aDiscardedIndexationFailsWithoutActivating() {
    when(manualRepository.activateIfIndexing(any(UUID.class), any(Instant.class))).thenReturn(0);

    HelpManual accepted = service.submit(canonicalZip(), "m.zip", student(), userId);

    verify(manualRepository).updateStatus(
        eq(accepted.id()), eq(HelpManualStatus.FAILED), any(String.class), isNull());
  }

  @Test
  void aVersionRaceIsAConflict() {
    doThrow(new org.springframework.dao.DuplicateKeyException("dup")).when(manualRepository)
        .save(any(HelpManual.class));

    assertThatThrownBy(() -> service.submit(canonicalZip(), "m.zip", student(), userId))
        .isInstanceOf(HelpManualConflictException.class);
    verify(stepImagePort, never()).saveAll(any(), anyList(), anyList());
  }

  @Test
  void aPdfStillTakesThePdfPathAndKeepsItsFormat() {
    byte[] notPdf = "no es un pdf".getBytes(StandardCharsets.UTF_8);

    assertThatThrownBy(() -> service.submit(notPdf, "x.pdf", student(), userId))
        .isInstanceOf(HelpPdfValidationException.class);
    verify(stepImagePort, never()).saveAll(any(), anyList(), anyList());
    verifyNothingRegistered();
  }

  @Test
  void theLegacyConstructorDoesNotOpenZipFiles() {
    PlatformTransactionManager legacyTransactions = mock(PlatformTransactionManager.class);
    HelpManualIngestionService legacy = new HelpManualIngestionService(
        manualRepository, new HelpManualContentStore(chunkRepository, mock(HelpFeatureRoutePort.class)),
        new HelpManualReader(mock(HelpPdfExtractor.class), mock(HelpManualParser.class),
            new HelpManualLimits(LIMIT)),
        new HelpManualEmbedder(embeddingService, manualRepository, 32, 15000L, 5000),
        legacyTransactions, Runnable::run);

    assertThatThrownBy(() -> legacy.submit(canonicalZip(), "m.zip", student(), userId))
        .isInstanceOf(HelpPdfValidationException.class);
    verifyNothingRegistered();
  }

  private void verifyNothingRegistered() {
    verify(manualRepository, never()).save(any(HelpManual.class));
    verify(stepImagePort, never()).saveAll(any(), anyList(), anyList());
  }
}

package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpFeatureRoutePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpManualChunkRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpManualRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.FixedModelEmbeddingService;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudience;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpBlockType;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManual;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpSourceFormat;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManualChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManualConflictException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManualStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpPublishReport;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpPdfTooLargeException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpPdfValidationException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpScope;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;

class HelpManualIngestionServiceTest {

  private static final byte[] PDF = "%PDF-1.4 dummy content".getBytes();

  private HelpManualRepositoryPort manualRepository;
  private HelpManualChunkRepositoryPort chunkRepository;
  private HelpFeatureRoutePort featureRoutePort;
  private HelpPdfExtractor pdfExtractor;
  private HelpManualParser manualParser;
  private FixedModelEmbeddingService embeddingService;
  private HelpManualEmbedder embedder;
  private HelpManualIngestionService ingestionService;

  private final UUID userId = UUID.randomUUID();
  private HelpMarkdownIngestion markdownIngestion;
  private final List<HelpExtractedPage> pages = List.of(new HelpExtractedPage(1, "MANUAL DE AYUDA PARA ESTUDIANTES"));

  // Un PDF nunca entra al camino Markdown: si lo hiciera, el test falla acá y no con un NPE.
  @AfterEach
  void pdfNeverTouchesTheMarkdownPath() {
    verifyNoInteractions(markdownIngestion);
  }

  @BeforeEach
  void setUp() {
    markdownIngestion = mock(HelpMarkdownIngestion.class);
    manualRepository = mock(HelpManualRepositoryPort.class);
    chunkRepository = mock(HelpManualChunkRepositoryPort.class);
    featureRoutePort = mock(HelpFeatureRoutePort.class);
    pdfExtractor = mock(HelpPdfExtractor.class);
    manualParser = mock(HelpManualParser.class);
    embeddingService = mock(FixedModelEmbeddingService.class);
    PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);
    when(transactionManager.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
    when(manualRepository.nextVersion(any(), any())).thenReturn(1);
    when(pdfExtractor.extractPages(PDF)).thenReturn(pages);
    when(manualParser.parse(pages)).thenReturn(parsed(feature("1. Entrá a «Resumen».")));
    when(embeddingService.embedBatch(anyList(), any(Duration.class))).thenAnswer(call ->
        ((List<?>) call.getArgument(0)).stream()
            .map(text -> new EmbeddingResult(new float[] {1f, 0f}, "p", "m")).toList());

    // Ejecutor directo: la indexación corre en el mismo hilo para poder verificarla.
    embedder = new HelpManualEmbedder(embeddingService, manualRepository, 32, 15000L, 5000);
    when(manualRepository.activateIfIndexing(any(UUID.class), any(Instant.class))).thenReturn(1);
    ingestionService = serviceOn(transactionManager, Runnable::run);
  }

  private HelpManualIngestionService serviceOn(
      PlatformTransactionManager transactionManagerParam, java.util.concurrent.Executor executor) {
    return new HelpManualIngestionService(
        manualRepository, new HelpManualReader(pdfExtractor, manualParser, new HelpManualLimits(26214400L)),
        embedder, new HelpManualActivator(manualRepository,
            new HelpManualContentStore(chunkRepository, featureRoutePort), transactionManagerParam),
        executor, markdownIngestion);
  }

  private HelpManualTarget student() {
    return new HelpManualTarget(HelpAudience.STUDENT, HelpScope.PLATFORM, null);
  }

  private HelpParsedFeature feature(String procedure) {
    return new HelpParsedFeature(12, "Monitoreo", "12.1", "Consultar el resumen", 1,
        Map.of(HelpBlockType.PROCEDIMIENTO, procedure), null);
  }

  private static HelpParsedManual parsed(HelpParsedFeature... features) {
    return new HelpParsedManual(List.of(features), List.of(), HelpManualRules.report(features.length, 0, List.of()));
  }

  private HelpManual saved() {
    ArgumentCaptor<HelpManual> saved = ArgumentCaptor.forClass(HelpManual.class);
    verify(manualRepository).save(saved.capture());
    return saved.getValue();
  }

  private String failureReason() {
    ArgumentCaptor<String> reason = ArgumentCaptor.forClass(String.class);
    verify(manualRepository).updateStatus(any(UUID.class), eq(HelpManualStatus.FAILED), reason.capture(), isNull());
    return reason.getValue();
  }

  @Test
  void submitRegistersAsIndexingAndThenIndexesAndReplacesTheCurrentManual() {
    HelpManual accepted = ingestionService.submit(PDF, "manual.pdf", student(), userId);

    assertThat(accepted.status()).isEqualTo(HelpManualStatus.INDEXING);
    assertThat(accepted.audience()).isEqualTo(HelpAudience.STUDENT);
    verify(manualRepository).save(any(HelpManual.class));
    verify(manualRepository).deleteSuperseded(HelpAudience.STUDENT, null, accepted.id());
    verify(chunkRepository).saveAll(anyList());
    verify(manualRepository).activateIfIndexing(eq(accepted.id()), any(Instant.class));
    verify(manualRepository).updateCounts(accepted.id(), 1, 1);
  }

  @Test
  void aCoverForAnotherAudienceIsRejectedBeforeRegisteringAnything() {
    HelpManualTarget gestor = new HelpManualTarget(HelpAudience.GESTOR, HelpScope.PLATFORM, null);

    assertThatThrownBy(() -> ingestionService.submit(PDF, "manual.pdf", gestor, userId))
        .isInstanceOf(HelpPdfValidationException.class)
        .hasMessageContaining("STUDENT").hasMessageContaining("GESTOR");
    verify(manualRepository, never()).save(any(HelpManual.class));
  }

  @Test
  void aCoverWithoutARecognizableTitleIsRejected() {
    when(pdfExtractor.extractPages(PDF)).thenReturn(List.of(new HelpExtractedPage(1, "Sin título reconocible")));

    assertThatThrownBy(() -> ingestionService.submit(PDF, "manual.pdf", student(), userId))
        .isInstanceOf(HelpPdfValidationException.class).hasMessageContaining("MANUAL DE AYUDA PARA");
    verify(manualRepository, never()).save(any(HelpManual.class));
  }

  @Test
  void theResponseDoesNotWaitForTheIndexing() {
    java.util.concurrent.atomic.AtomicReference<Runnable> queued = new java.util.concurrent.atomic.AtomicReference<>();
    HelpManualIngestionService async = serviceOn(mock(PlatformTransactionManager.class), queued::set);

    HelpManual accepted = async.submit(PDF, "manual.pdf", student(), userId);

    assertThat(accepted.status()).isEqualTo(HelpManualStatus.INDEXING);
    assertThat(queued.get()).isNotNull();
    // La lectura del PDF ya ocurrió en el pedido; los embeddings esperan en la cola.
    verify(pdfExtractor).extractPages(PDF);
    verify(embeddingService, never()).embedBatch(anyList(), any(Duration.class));
    verify(chunkRepository, never()).saveAll(anyList());
  }

  @Test
  void theAcceptedManualAndTheQueuedTaskDoNotRetainThePdf() {
    java.util.concurrent.atomic.AtomicReference<Runnable> queued = new java.util.concurrent.atomic.AtomicReference<>();
    HelpManualIngestionService async = serviceOn(mock(PlatformTransactionManager.class), queued::set);

    HelpManual accepted = async.submit(PDF, "manual.pdf", student(), userId);

    assertThat(accepted.pdfBytes()).isEmpty();
    org.mockito.ArgumentCaptor<HelpManual> saved = org.mockito.ArgumentCaptor.forClass(HelpManual.class);
    verify(manualRepository).save(saved.capture());
    assertThat(saved.getValue().pdfBytes()).isEqualTo(PDF);
    // El PDF se leyó una sola vez, en el pedido: la tarea encolada solo lleva las guías.
    verify(pdfExtractor).extractPages(PDF);
    assertThat(queued.get()).isNotNull();
  }

  @Test
  void aFileNameLongerThanTheColumnIsShortenedKeepingTheExtension() {
    ingestionService.submit(PDF, "a".repeat(300) + ".pdf", student(), userId);

    org.mockito.ArgumentCaptor<HelpManual> saved = org.mockito.ArgumentCaptor.forClass(HelpManual.class);
    verify(manualRepository).save(saved.capture());
    assertThat(saved.getValue().fileName()).hasSize(255).endsWith(".pdf");
  }

  @Test
  void submitRejectsEmptyBytes() {
    assertThatThrownBy(() -> ingestionService.submit(null, "manual.pdf", student(), userId))
        .isInstanceOf(HelpPdfValidationException.class);
    assertThatThrownBy(() -> ingestionService.submit(new byte[0], "manual.pdf", student(), userId))
        .isInstanceOf(HelpPdfValidationException.class);
  }

  @Test
  void oversizedPdfIsRejectedWith413Semantics() {
    byte[] huge = new byte[25 * 1024 * 1024 + 1];

    assertThatThrownBy(() -> ingestionService.submit(huge, "grande.pdf", student(), userId))
        .isInstanceOf(HelpPdfTooLargeException.class)
        .hasMessageContaining("25 MB");
  }

  @Test
  void aSecondUploadForTheSameRoleWhileOneIsIndexingIsAConflict() {
    when(manualRepository.existsIndexing(HelpAudience.STUDENT, null)).thenReturn(true);

    assertThatThrownBy(() -> ingestionService.submit(PDF, "m.pdf", student(), userId))
        .isInstanceOf(HelpManualConflictException.class)
        .hasMessageContaining("indexándose");
    verify(manualRepository, never()).save(any(HelpManual.class));
    verify(pdfExtractor, never()).extractPages(any());
  }

  @Test
  void aPreviousFailedAttemptIsDeletedWhenTheNextUploadArrives() {
    UUID failedId = UUID.randomUUID();
    HelpManual failed = new HelpManual(failedId, HelpScope.PLATFORM, null, HelpAudience.STUDENT, 1,
        HelpManualStatus.FAILED, "viejo.pdf", 10, 0, 0, new byte[0], "x", userId, Instant.now(), null, HelpSourceFormat.PDF, null);
    when(manualRepository.findAll(HelpAudience.STUDENT, HelpManualStatus.FAILED, null)).thenReturn(List.of(failed));

    ingestionService.submit(PDF, "m.pdf", student(), userId);

    verify(manualRepository).deleteById(failedId);
  }

  @Test
  void concurrentUploadLosingTheVersionNumberIsAConflict() {
    doThrow(new DuplicateKeyException("uk")).when(manualRepository).save(any(HelpManual.class));

    assertThatThrownBy(() -> ingestionService.submit(PDF, "m.pdf", student(), userId))
        .isInstanceOf(HelpManualConflictException.class);
  }

  @Test
  void aManualWithoutPublishableFeaturesIsRejectedBeforeRegisteringAnything() {
    when(manualParser.parse(pages)).thenReturn(parsed());

    assertThatThrownBy(() -> ingestionService.submit(PDF, "manual.pdf", student(), userId))
        .isInstanceOf(HelpPdfValidationException.class)
        .hasMessageContaining("ninguna funcionalidad válida");
    verify(manualRepository, never()).save(any(HelpManual.class));
    verify(manualRepository, never()).updateStatus(any(), any(), any(), any());
  }

  @Test
  void theReportAndThePageCountAreStoredWhenTheManualIsRegistered() {
    HelpPublishReport.Entry skipped = new HelpPublishReport.Entry("SKIPPED", "FEATURE_NUMBER_DUPLICATED", "12.1",
        "Repetida", "El número 12.1 está repetido (página 2)", null);
    when(manualParser.parse(pages)).thenReturn(new HelpParsedManual(List.of(feature("1. Entrá.")), List.of(),
        HelpManualRules.report(1, 0, List.of(skipped))));

    ingestionService.submit(PDF, "manual.pdf", student(), userId);

    HelpManual registered = saved();
    assertThat(registered.sourceFormat()).isEqualTo(HelpSourceFormat.PDF);
    assertThat(registered.pageCount()).isEqualTo(1);
    assertThat(registered.report().skippedFeatures()).isEqualTo(1);
    assertThat(registered.report().imageCount()).isZero();
    assertThat(registered.report().entries()).containsExactly(skipped);
  }

  @Test
  void anUnreadablePdfIsRejectedBeforeRegisteringAnything() {
    when(pdfExtractor.extractPages(PDF)).thenThrow(new HelpPdfValidationException("No se pudo procesar el archivo PDF"));

    assertThatThrownBy(() -> ingestionService.submit(PDF, "m.pdf", student(), userId))
        .isInstanceOf(HelpPdfValidationException.class)
        .hasMessageContaining("No se pudo procesar");
    verify(manualRepository, never()).save(any(HelpManual.class));
  }

  @Test
  void embeddingFailureIsRetriedOnceAndThenTheManualEndsFailed() {
    when(embeddingService.embedBatch(anyList(), any(Duration.class))).thenThrow(new RuntimeException("AI Gateway timeout"));

    ingestionService.submit(PDF, "m.pdf", student(), userId);

    verify(embeddingService, times(2)).embedBatch(anyList(), any(Duration.class));
    assertThat(failureReason()).startsWith("Error interno al indexar").doesNotContain("AI Gateway timeout");
    verify(manualRepository, never()).deleteSuperseded(any(), any(), any());
  }

  @Test
  void aBatchThatFailsOnceIsRetriedAndTheManualIsStillActivated() {
    when(embeddingService.embedBatch(anyList(), any(Duration.class)))
        .thenThrow(new RuntimeException("timeout"))
        .thenReturn(List.of(new EmbeddingResult(new float[] {1f, 0f}, "p", "m")));

    HelpManual accepted = ingestionService.submit(PDF, "m.pdf", student(), userId);

    verify(manualRepository).activateIfIndexing(eq(accepted.id()), any(Instant.class));
  }

  @Test
  void aProviderReturningFewerEmbeddingsThanRequestedFailsTheManual() {
    when(embeddingService.embedBatch(anyList(), any(Duration.class))).thenReturn(List.of());

    ingestionService.submit(PDF, "m.pdf", student(), userId);

    assertThat(failureReason()).startsWith("Error interno al indexar");
  }

  @Test
  void concurrentActivationIsAConflictAndTheNewVersionEndsFailed() {
    doThrow(new DuplicateKeyException("one-active")).when(chunkRepository).saveAll(anyList());

    ingestionService.submit(PDF, "m.pdf", student(), userId);

    // Todo ocurre en la misma transacción: al fallar el guardado, se revierte la activación.
    assertThat(failureReason()).contains("otra carga");
  }

  @Test
  void anIndexingThatTheReaperAlreadyFailedCannotActivateAndItsTransactionRollsBack() {
    when(manualRepository.activateIfIndexing(any(UUID.class), any(Instant.class))).thenReturn(0);

    ingestionService.submit(PDF, "m.pdf", student(), userId);

    // El borrado ocurre en la misma transacción y se revierte al lanzar el conflicto.
    assertThat(failureReason()).contains("descartada");
    verify(chunkRepository, never()).saveAll(anyList());
  }

  @Test
  void aRejectedTaskLeavesTheManualFailedInsteadOfIndexingForever() {
    HelpManualIngestionService rejecting = serviceOn(mock(PlatformTransactionManager.class), task -> {
          throw new java.util.concurrent.RejectedExecutionException("apagando");
        });

    assertThatThrownBy(() -> rejecting.submit(PDF, "m.pdf", student(), userId))
        .isInstanceOf(java.util.concurrent.RejectedExecutionException.class);
    assertThat(failureReason()).contains("encolar");
  }

  @Test
  void aVeryLongFailureReasonIsTruncatedToWhatTheColumnAccepts() {
    doThrow(new HelpManualConflictException("x".repeat(2000))).when(chunkRepository).saveAll(anyList());

    ingestionService.submit(PDF, "m.pdf", student(), userId);

    assertThat(failureReason()).hasSize(500);
  }

  @Test
  void anUnexpectedErrorWithoutMessageStillRecordsAReason() {
    doThrow(new IllegalStateException()).when(chunkRepository).saveAll(anyList());

    ingestionService.submit(PDF, "m.pdf", student(), userId);

    assertThat(failureReason()).startsWith("Error interno al indexar");
  }

  @Test
  void aLongBlockIsEmbeddedInSegmentsAndStoredWholeWithTheAveragedVector() {
    String longProcedure = "paso ".repeat(800);
    when(manualParser.parse(pages)).thenReturn(parsed(feature(longProcedure)));
    when(embeddingService.embedBatch(anyList(), any(Duration.class))).thenAnswer(call -> {
      List<?> texts = (List<?>) call.getArgument(0);
      return java.util.stream.IntStream.range(0, texts.size())
          .mapToObj(i -> new EmbeddingResult(i == 0 ? new float[] {3f, 0f} : new float[] {0f, 4f}, "p", "m"))
          .toList();
    });

    ingestionService.submit(PDF, "m.pdf", student(), userId);

    @SuppressWarnings("unchecked")
    ArgumentCaptor<List<HelpManualChunk>> saved = ArgumentCaptor.forClass(List.class);
    verify(chunkRepository).saveAll(saved.capture());
    HelpManualChunk chunk = saved.getValue().get(0);
    assertThat(chunk.content()).hasSize(longProcedure.length());
    float[] vector = chunk.embedding();
    assertThat(vector[0] * vector[0] + vector[1] * vector[1]).isCloseTo(1f, org.assertj.core.data.Offset.offset(1e-4f));
    assertThat(vector[0]).isPositive();
    assertThat(vector[1]).isPositive();
  }

  @Test
  void embeddingsAreRequestedInBatchesAndEachOneRecordsProgress() {
    embedder = new HelpManualEmbedder(embeddingService, manualRepository, 2, 15000L, 5000);
    ingestionService = serviceOn(mock(PlatformTransactionManager.class), Runnable::run);
    when(manualParser.parse(pages)).thenReturn(parsed(
        new HelpParsedFeature(12, "Monitoreo", "12.1", "Uno", 1, Map.of(
            HelpBlockType.LOGICA, "a", HelpBlockType.UBICACION, "b", HelpBlockType.PROCEDIMIENTO, "c",
            HelpBlockType.RESULTADO, "d", HelpBlockType.ERRORES, "e"), null)));

    HelpManual accepted = ingestionService.submit(PDF, "m.pdf", student(), userId);

    verify(embeddingService, times(3)).embedBatch(anyList(), any(Duration.class));
    // Una al arrancar la tarea y una por lote: el PDF ya no se lee en segundo plano.
    verify(manualRepository, times(4)).touchProgress(eq(accepted.id()), any(Instant.class));
  }

  @Test
  void aBlockWithoutVectorFailsTheManualInsteadOfActivatingItIncomplete() {
    when(embeddingService.embedBatch(anyList(), any(Duration.class)))
        .thenReturn(java.util.Collections.singletonList(new EmbeddingResult(null, "p", "m")));

    HelpManual accepted = ingestionService.submit(PDF, "m.pdf", student(), userId);

    verify(manualRepository, never()).activateIfIndexing(eq(accepted.id()), any(Instant.class));
    verify(chunkRepository, never()).saveAll(anyList());
    assertThat(failureReason()).startsWith("Error interno al indexar");
  }

  @Test
  void aFailedAttemptIsKeptWhenTheNewUploadCannotBeRegistered() {
    HelpManual failed = new HelpManual(UUID.randomUUID(), HelpScope.PLATFORM, null, HelpAudience.STUDENT, 1,
        HelpManualStatus.FAILED, "viejo.pdf", 10, 0, 0, new byte[0], "x", userId, Instant.now(), null, HelpSourceFormat.PDF, null);
    when(manualRepository.findAll(HelpAudience.STUDENT, HelpManualStatus.FAILED, null)).thenReturn(List.of(failed));
    doThrow(new DuplicateKeyException("uk")).when(manualRepository).save(any(HelpManual.class));

    assertThatThrownBy(() -> ingestionService.submit(PDF, "m.pdf", student(), userId))
        .isInstanceOf(HelpManualConflictException.class);

    verify(manualRepository, never()).deleteById(failed.id());
  }

  @Test
  void aJvmErrorIsNotSwallowedAndTheReaperDiscardsTheManual() {
    when(embeddingService.embedBatch(anyList(), any(Duration.class))).thenThrow(new StackOverflowError());

    assertThatThrownBy(() -> ingestionService.submit(PDF, "m.pdf", student(), userId))
        .isInstanceOf(StackOverflowError.class);
    verify(manualRepository, never()).updateStatus(any(), eq(HelpManualStatus.FAILED), any(), any());
  }

  @Test
  void theLogContextOfTheRequestTravelsToTheBackgroundThread() {
    org.slf4j.MDC.put("traceparent", "00-abc-def-01");
    java.util.concurrent.atomic.AtomicReference<String> seen = new java.util.concurrent.atomic.AtomicReference<>();
    when(embeddingService.embedBatch(anyList(), any(Duration.class))).thenAnswer(call -> {
      seen.set(org.slf4j.MDC.get("traceparent"));
      return List.of(new EmbeddingResult(new float[] {1f, 0f}, "p", "m"));
    });
    java.util.concurrent.ExecutorService other = java.util.concurrent.Executors.newSingleThreadExecutor();
    try {
      HelpManualIngestionService async = serviceOn(mock(PlatformTransactionManager.class), other);
      async.submit(PDF, "m.pdf", student(), userId);
      other.shutdown();
      assertThat(other.awaitTermination(10, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    } finally {
      org.slf4j.MDC.clear();
    }

    assertThat(seen.get()).isEqualTo("00-abc-def-01");
  }

  @Test
  void aFailureWithoutMessageStillRecordsAReason() {
    doThrow(new HelpManualConflictException(null)).when(chunkRepository).saveAll(anyList());

    ingestionService.submit(PDF, "m.pdf", student(), userId);

    assertThat(failureReason()).isEqualTo("Error de indexación");
  }

  @Test
  void anIntegrityViolationThatIsNotADuplicateIsNotReportedAsAConflict() {
    doThrow(new org.springframework.dao.DataIntegrityViolationException("value too long"))
        .when(manualRepository).save(any(HelpManual.class));

    assertThatThrownBy(() -> ingestionService.submit(PDF, "m.pdf", student(), userId))
        .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
  }

  @Test
  void aFileThatIsNotAPdfIsRejectedBeforeRegisteringAnything() {
    byte[] exe = "MZ-no-es-un-pdf-pero-es-largo".getBytes();

    assertThatThrownBy(() -> ingestionService.submit(exe, "m.exe", student(), userId))
        .isInstanceOf(ar.edu.utn.frc.tup.piv.llm.domain.help.HelpPdfValidationException.class)
        .hasMessageContaining("%PDF");
    verify(manualRepository, never()).save(any(HelpManual.class));
    verify(manualRepository, never()).existsIndexing(any(), any());
  }

  @Test
  void rutasDelPDFSeUpserteanAlActivarElManual() {
    when(manualParser.parse(pages)).thenReturn(parsed(
        new HelpParsedFeature(12, "Monitoreo", "12.1", "Consultar el resumen", 1,
            Map.of(HelpBlockType.PROCEDIMIENTO, "1. Hacé clic."), "/admin/resumen"),
        new HelpParsedFeature(12, "Monitoreo", "12.2", "Configurar umbrales", 1,
            Map.of(HelpBlockType.PROCEDIMIENTO, "2. Tocá umbral."), null)));

    ingestionService.submit(PDF, "manual.pdf", student(), userId);

    ArgumentCaptor<List<HelpFeatureRoutePort.Stored>> captor = ArgumentCaptor.forClass(List.class);
    verify(featureRoutePort).insertIfAbsent(eq(HelpAudience.STUDENT), captor.capture(), eq(userId));
    List<HelpFeatureRoutePort.Stored> entries = captor.getValue();
    assertThat(entries).hasSize(1);
    assertThat(entries.get(0).titleKey()).isEqualTo("consultar el resumen");
    assertThat(entries.get(0).featureTitle()).isEqualTo("Consultar el resumen");
    assertThat(entries.get(0).featureNumber()).isEqualTo("12.1");
    assertThat(entries.get(0).route()).isEqualTo("/admin/resumen");
  }

  @Test
  void unManualDeOrganizacionNoEscribeEnLaTablaDeRutasDePlataforma() {
    when(manualParser.parse(pages)).thenReturn(parsed(
        new HelpParsedFeature(12, "Monitoreo", "12.1", "Consultar el resumen", 1,
            Map.of(HelpBlockType.PROCEDIMIENTO, "1. Hacé clic."), "/admin/resumen")));
    HelpManualTarget organization = new HelpManualTarget(
        HelpAudience.STUDENT, HelpScope.ORGANIZATION, java.util.UUID.randomUUID());

    ingestionService.submit(PDF, "manual.pdf", organization, userId);

    verify(featureRoutePort, never()).upsertAll(any(), anyList(), any());
    verify(featureRoutePort, never()).insertIfAbsent(any(), anyList(), any());
  }

  @Test
  void unaRutaYaGuardadaNoSePisaConLaDelPDF() {
    when(manualParser.parse(pages)).thenReturn(parsed(
        new HelpParsedFeature(12, "Monitoreo", "12.1", "Consultar el resumen", 1,
            Map.of(HelpBlockType.PROCEDIMIENTO, "1. Hacé clic."), "/admin/resumen")));

    ingestionService.submit(PDF, "manual.pdf", student(), userId);

    // El PDF nunca usa el upsert: solo inserta si no hay ruta guardada.
    verify(featureRoutePort, never()).upsertAll(any(), anyList(), any());
    verify(featureRoutePort).insertIfAbsent(eq(HelpAudience.STUDENT), anyList(), eq(userId));
  }

  @Test
  void sinRutasEnElPDFNoSeEscribeNadaEnLaTablaDeRutas() {
    when(manualParser.parse(pages)).thenReturn(parsed(
        new HelpParsedFeature(12, "Monitoreo", "12.1", "Consultar el resumen", 1,
            Map.of(HelpBlockType.PROCEDIMIENTO, "1. Hacé clic."), null)));

    ingestionService.submit(PDF, "manual.pdf", student(), userId);

    verify(featureRoutePort, never()).upsertAll(any(), anyList(), any());
    verify(featureRoutePort, never()).insertIfAbsent(any(), anyList(), any());
  }
}

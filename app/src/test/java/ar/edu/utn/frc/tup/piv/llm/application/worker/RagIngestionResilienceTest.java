package ar.edu.utn.frc.tup.piv.llm.application.worker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagIngestionWorkerQueuePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagReindexStore;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.application.service.EmbeddingInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagMaterialIndexer;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagMetrics;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagReindexService;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.BudgetExceededException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiDisabledException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.InvalidEmbeddingException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ProviderUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.CourseContentPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DiagramDetectionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentExtractionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.HtmlExtractionException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialStagingPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ObjectDownloadPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.OcrPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagErrorClassifier;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagJobState;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SourceType;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.UrlExtractionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.VideoTranscriptPort;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.RepetitionInfo;

/** Casos borde de la ingesta RAG (EP-09): ninguna falla recuperable descarta el
 * material en el primer intento y el reindexado converge. Los casos aleatorios
 * usan semilla fija: repetir la misma semilla repite la corrida. */
class RagIngestionResilienceTest {

  /** Instante fijo: el backoff del worker es determinista. */
  private static final Instant NOW = Instant.parse("2026-10-23T12:00:00Z");
  private static final OffsetDateTime NOW_UTC = NOW.atOffset(ZoneOffset.UTC);
  private static final UUID COHORT = UUID.randomUUID();
  private static final int MAX_ATTEMPTS = 4;
  private static final List<Duration> BACKOFF =
      List.of(Duration.ofSeconds(30), Duration.ofSeconds(120), Duration.ofSeconds(300));
  private static final String ACTIVE_MODEL = "fake:e5";
  private static final RagErrorClassifier CLASSIFIER = new RagErrorClassifier();

  private final RagMaterialIndexer ingestion = mock(RagMaterialIndexer.class);
  private final UrlExtractionPort urlExtraction = mock(UrlExtractionPort.class);
  private final RagIngestionFailureReporter failures = mock(RagIngestionFailureReporter.class);
  private final MaterialStagingPort staging = mock(MaterialStagingPort.class);

  private InMemoryQueue queue;

  @BeforeEach
  void setUp() {
    when(urlExtraction.extractMainText(any())).thenReturn("contenido del material");
  }

  private static RagIngestionJob job() {
    return new RagIngestionJob(
        new RagIngestionJob.Identity(UUID.randomUUID(), COHORT),
        new RagIngestionJob.Source(
            "m1", SourceType.LINK, "https://x", null, 1,
            new RagIngestionJob.Correlation("tp", "req")),
        new RagIngestionJob.Progress(RagJobState.QUEUED, 0, null, null));
  }

  private static RagDocument document() {
    return new RagDocument(
        new RagDocument.Identity(UUID.randomUUID(), COHORT, OffsetDateTime.now()),
        new RagDocument.Metadata("doc", 1, 1, 1, "p"),
        new RagDocument.Lifecycle(true));
  }

  private RagIngestionJobWorker worker(CourseAiGuard guard) {
    var dependencies =
        new RagIngestionJobWorker.Dependencies(
            queue,
            ingestion,
            new RagIngestionJobWorker.Extractors(
                urlExtraction,
                new RagIngestionJobWorker.Extractors.Downloads(
                    mock(CourseContentPort.class),
                    mock(ObjectDownloadPort.class),
                    staging),
                mock(VideoTranscriptPort.class),
                new RagIngestionJobWorker.Extractors.Documents(
                    mock(DocumentExtractionPort.class),
                    mock(DiagramDetectionPort.class),
                    mock(OcrPort.class))),
            failures,
            new RagMetrics());
    var options =
        new RagIngestionJobWorker.Options(
            true, 25L * 1024 * 1024, Clock.fixed(NOW, ZoneOffset.UTC), BACKOFF,
            Duration.ofSeconds(30));
    return guard == null
        ? new RagIngestionJobWorker(dependencies, options, Duration.ofMinutes(15), MAX_ATTEMPTS)
        : new RagIngestionJobWorker(
            dependencies, options, guard, Duration.ofMinutes(15), MAX_ATTEMPTS);
  }

  private void startJob() {
    queue = new InMemoryQueue(job());
    when(failures.completeAndReport(any(), any(), anyInt()))
        .thenAnswer(invocation -> queue.succeed());
    when(failures.deferAndReport(any())).thenAnswer(invocation -> queue.defer());
    when(failures.requeueOwned(any(), anyInt(), any(), any()))
        .thenAnswer(invocation -> {
          queue.requeue(
              invocation.getArgument(0, RagIngestionJob.class).id(),
              invocation.getArgument(1),
              invocation.getArgument(2),
              invocation.getArgument(3));
          return true;
        });
    doAnswer(invocation -> {
      queue.deadLetter((int) invocation.getArgument(1));
      return null;
    }).when(failures).discardAndReport(any(), anyInt(), any(), any());
    doAnswer(invocation -> {
      queue.fail((int) invocation.getArgument(1));
      return null;
    }).when(failures).reportFailed(any(), anyInt(), any(), any());
  }

  /** Catálogo de fallas de R01: recuperables y permanentes mezcladas. */
  private static RuntimeException failure(int pick) {
    return switch (pick) {
      case 0 -> new ProviderException(
          "PROVIDER_INVOCATION_FAILED", "motor caído", null,
          ProviderFailure.of(ProviderFailureCategory.PROVIDER_FAILURE));
      case 1 -> new EmbeddingTimeoutException("timeout");
      case 2 -> new ProviderUnavailableException("503");
      case 3 -> new BudgetExceededException(ModelFunction.EMBEDDING, "agotado");
      case 4 -> new InvalidEmbeddingException("dimensión");
      case 5 -> new ProviderException(
          "PROVIDER_INVOCATION_FAILED", "desconocido", null, ProviderFailure.UNKNOWN);
      case 6 -> new IllegalStateException("raro");
      default -> new HtmlExtractionException("https://x", 500);
    };
  }

  private static boolean recoverable(RuntimeException failure) {
    return CLASSIFIER.isTransient(failure);
  }

  @RepeatedTest(20)
  void aRecoverableFailureNeverDeadLettersOnTheFirstAttempt(RepetitionInfo repetition) {
    Random random = new Random(repetition.getCurrentRepetition());
    startJob();
    Deque<RuntimeException> script = new ArrayDeque<>();
    int count = 1 + random.nextInt(8);
    for (int i = 0; i < count; i++) {
      script.add(failure(random.nextInt(8)));
    }
    boolean allRecoverable = script.stream().allMatch(RagIngestionResilienceTest::recoverable);
    RuntimeException firstFailure = script.peekFirst();
    when(ingestion.ingestText(any(), anyList(), any()))
        .thenAnswer(invocation -> {
          RuntimeException next = script.poll();
          if (next != null) {
            throw next;
          }
          return new RagMaterialIndexer.Indexed(document(), 1);
        });

    var worker = worker(null);
    for (int cycle = 0; cycle < 10 && queue.state() == RagJobState.QUEUED; cycle++) {
      queue.advance();
      worker.processNext();
    }

    assertThat(queue.state())
        .as("la semilla %s terminó en un estado permitido", repetition.getCurrentRepetition())
        .isIn(RagJobState.SUCCEEDED, RagJobState.FAILED, RagJobState.DEAD_LETTER);
    if (allRecoverable && count < MAX_ATTEMPTS) {
      assertThat(queue.state()).isEqualTo(RagJobState.SUCCEEDED);
    }
    if (queue.state() == RagJobState.DEAD_LETTER
        && firstFailure != null
        && recoverable(firstFailure)) {
      // Un DLQ tras una primera falla recuperable solo se admite agotando los
      // intentos, nunca en el primer paso.
      assertThat(queue.attempts()).isGreaterThanOrEqualTo(2);
    }
  }

  @RepeatedTest(20)
  void anOscillatingAiModeNeverSendsTheJobToDeadLetter(RepetitionInfo repetition) {
    Random random = new Random(repetition.getCurrentRepetition());
    startJob();
    CourseAiGuard guard = mock(CourseAiGuard.class);
    when(guard.allowsRag(COHORT)).thenReturn(true);
    when(ingestion.ingestText(any(), anyList(), any()))
        .thenAnswer(invocation -> {
          if (random.nextBoolean()) {
            throw new CourseAiDisabledException(COHORT, AiCallDomain.RAG);
          }
          return new RagMaterialIndexer.Indexed(document(), 1);
        });

    var worker = worker(guard);
    for (int cycle = 0; cycle < 6; cycle++) {
      worker.processNext();
      if (queue.state() == RagJobState.SUCCEEDED) {
        break;
      }
      if (queue.state() == RagJobState.DEFERRED_NO_AI) {
        queue.resume();
      }
    }
    // Cierra el último ciclo si el trabajo quedó reanudado y sin procesar.
    if (queue.state() == RagJobState.QUEUED) {
      worker.processNext();
    }

    assertThat(queue.state())
        .as("la semilla %s no debe descartar material por un cambio de modo", repetition.getCurrentRepetition())
        .isIn(RagJobState.SUCCEEDED, RagJobState.DEFERRED_NO_AI);
  }

  @Test
  void randomEmbeddingFailuresConvergeToTheActiveModel() {
    var store = new InMemoryReindexStore(40);
    var embeddings = mock(EmbeddingInvocationService.class);
    Random random = new Random(20261023L);
    when(embeddings.embedBatch(anyList(), any()))
        .thenAnswer(invocation -> {
          if (random.nextInt(5) == 0) {
            throw new EmbeddingTimeoutException("lote cortado");
          }
          List<String> texts = invocation.getArgument(0);
          List<EmbeddingResult> results = new ArrayList<>();
          for (int i = 0; i < texts.size(); i++) {
            results.add(
                random.nextInt(4) == 0
                    ? null
                    : new EmbeddingResult(new float[] {0.1f, 0.2f}, "fake", "e5"));
          }
          return results;
        });
    var service = new RagReindexService(store, embeddings, 8, 8000);

    for (int cycle = 0; cycle < 60 && !store.isConverged(); cycle++) {
      try {
        service.reindexNextBatch();
      } catch (EmbeddingTimeoutException retryNextCycle) {
        // El worker real deja el lote pendiente para el próximo ciclo.
      }
    }

    assertThat(store.pendingCount()).isZero();
    assertThat(store.models()).hasSize(40).allMatch(ACTIVE_MODEL::equals);
  }

  /** Cola en memoria con una única fila: reproduce el ciclo real del worker. */
  private static final class InMemoryQueue implements RagIngestionWorkerQueuePort {
    private final RagIngestionJob seed;
    private RagJobState state = RagJobState.QUEUED;
    private int attempts;
    private OffsetDateTime now = NOW_UTC;
    private OffsetDateTime nextAttemptAt = NOW_UTC;
    private String lastError;

    private InMemoryQueue(RagIngestionJob seedParam) {
      this.seed = seedParam;
    }

    private RagJobState state() {
      return state;
    }

    private int attempts() {
      return attempts;
    }

    /** Avanza el reloj hasta el próximo intento programado. */
    private void advance() {
      if (nextAttemptAt.isAfter(now)) {
        now = nextAttemptAt;
      }
    }

    /** Simula que el trabajo diferido fue reanudado. */
    private void resume() {
      state = RagJobState.QUEUED;
      nextAttemptAt = now;
    }

    private boolean succeed() {
      state = RagJobState.SUCCEEDED;
      return true;
    }

    private boolean defer() {
      state = RagJobState.DEFERRED_NO_AI;
      return true;
    }

    private void deadLetter(int attemptsParam) {
      attempts = attemptsParam;
      state = RagJobState.DEAD_LETTER;
    }

    private void fail(int attemptsParam) {
      attempts = attemptsParam;
      state = RagJobState.FAILED;
    }

    @Override
    public Optional<RagIngestionJob> claimNextQueued() {
      if (state != RagJobState.QUEUED || nextAttemptAt.isAfter(now)) {
        return Optional.empty();
      }
      state = RagJobState.RUNNING;
      return Optional.of(
          new RagIngestionJob(
              seed.identity(), seed.source(),
              new RagIngestionJob.Progress(RagJobState.RUNNING, attempts, null, lastError)));
    }

    @Override
    public void touchRunning(Collection<UUID> ids) {
      // El latido no cambia el estado de esta prueba.
    }

    @Override
    public void requeue(UUID id, int attemptsParam, OffsetDateTime next, String reason) {
      attempts = attemptsParam;
      nextAttemptAt = next;
      lastError = reason;
      state = RagJobState.QUEUED;
    }

    @Override
    public boolean deferNoAi(UUID id) {
      state = RagJobState.DEFERRED_NO_AI;
      return true;
    }

    @Override
    public List<UUID> findCohortsWithDeferredAfter(UUID after, int limit) {
      return List.of();
    }

    @Override
    public int resumeDeferred(UUID cohortId, int maxAgeHours) {
      return 0;
    }

    @Override
    public int expireDeferred(UUID cohortId, int maxAgeHours) {
      return 0;
    }

    @Override
    public boolean isNoAiResultReported(UUID id) {
      return false;
    }

    // Fencing de la fila única: la prueba es el único worker sobre esa generación.

    @Override
    public boolean lockClaim(RagIngestionJob job) {
      return true;
    }

    @Override
    public boolean isCurrentClaim(RagIngestionJob job) {
      return true;
    }

    @Override
    public boolean lockCleanup(RagIngestionJob job) {
      return true;
    }

    @Override
    public void touchClaims(Collection<RagIngestionJob> jobs) {
      // El latido no cambia el estado de esta prueba.
    }
  }

  /** Cola de reindexado en memoria: solo los fragmentos sin vector siguen pendientes. */
  private static final class InMemoryReindexStore implements RagReindexStore {
    private final Map<UUID, String> pending = new LinkedHashMap<>();
    private final Map<UUID, String> models = new HashMap<>();

    private InMemoryReindexStore(int chunks) {
      for (int i = 0; i < chunks; i++) {
        pending.put(UUID.randomUUID(), "contenido " + i);
      }
    }

    private int pendingCount() {
      return pending.size();
    }

    private boolean isConverged() {
      return pending.isEmpty();
    }

    private Collection<String> models() {
      return models.values();
    }

    @Override
    public List<PendingChunk> claimBatch(int limit) {
      return claimBatch(limit, Set.of());
    }

    @Override
    public List<PendingChunk> claimBatch(int limit, Set<UUID> excludedCohorts) {
      return pending.entrySet().stream()
          .limit(limit)
          .map(entry -> new PendingChunk(entry.getKey(), entry.getValue(), COHORT))
          .toList();
    }

    @Override
    public int update(List<EmbeddedChunk> embedded) {
      int updated = 0;
      for (EmbeddedChunk chunk : embedded) {
        pending.remove(chunk.id());
        models.put(chunk.id(), chunk.embeddingModel());
        updated++;
      }
      return updated;
    }

    @Override
    public boolean renew(List<PendingChunk> chunks, Duration lease) {
      // Sin persistencia no hay vencimiento que respetar: el lote sigue siendo propio.
      return true;
    }

    @Override
    public void release(List<PendingChunk> chunks) {
      // La liberación solo suelta el claim: lo pendiente sigue pendiente.
    }

    @Override
    public Map<UUID, Integer> pendingByDocument(Collection<UUID> documentIds) {
      return Map.of();
    }
  }
}

package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentMentionLogPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagQueryGuardrail;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.infrastructure.agent.AgentSelfMentionSanitizer;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.port.ModerationDecisionUseCase;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecision;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

/** #6686 — idempotencia de punta a punta por message_id en AgentMentionService. */
class AgentMentionIdempotencyTest {

  private static final String COHORT = UUID.randomUUID().toString();
  private static final String STUDENT = "al-idem";
  private static final CallerIdentity ACTOR =
      new CallerIdentity("chat-service", UUID.randomUUID(), "req-1", "trace-1");

  private final InMemoryMentionLog log = new InMemoryMentionLog();
  private final QuotaRegistry quotas = new QuotaRegistry();
  private RagQueryService rag;
  private ModelInvocationService models;
  private AgentMentionService service;
  private ModerationDecisionUseCase moderation;
  private RagQueryGuardrail guardrail;

  private AgentMentionService serviceWaiting(Duration inFlightWait) {
    return new AgentMentionService(
        rag,
        models,
        moderation,
        new AgentMentionService.UsageTracking(quotas, null, null, log, inFlightWait),
        new AgentMentionService.Guardrails(new AgentSelfMentionSanitizer(), guardrail),
        1000L);
  }

  @BeforeEach
  void setUp() {
    rag = mock(RagQueryService.class);
    models = mock(ModelInvocationService.class);
    moderation = mock(ModerationDecisionUseCase.class);
    guardrail = mock(RagQueryGuardrail.class);
    when(guardrail.validate(anyString(), anyString()))
        .thenReturn(RagQueryGuardrail.ValidationResult.ok());
    when(moderation.decide(any()))
        .thenReturn(ModerationDecision.allow("m", "CLEAN", "mock", 5, "h"));
    when(models.invokeWithActor(eq(ModelFunction.AGENT), anyString(), anyString(), any(), any()))
        .thenReturn(new ModelInvocationResult("Una pila es LIFO.", "tok", "model-v1"));
    service = serviceWaiting(Duration.ofSeconds(5));
  }

  private static AgentMentionService.Request request(String messageId, String cohort) {
    return new AgentMentionService.Request(
        messageId, cohort, "th-1", "student", STUDENT, "@agente ¿qué es una pila?");
  }

  private static DocumentChunk chunk() {
    return DocumentChunk.nuevo(
            UUID.randomUUID(), UUID.randomUUID(), "apunte.pdf", 3, 0, "Una pila es LIFO.")
        .conSimilitud(0.9);
  }

  private int remainingQuota() {
    return quotas.getRemaining(QuotaRegistry.FUNCTION_AGENT, STUDENT);
  }

  @Test
  @DisplayName("Dos pedidos simultáneos con el mismo message_id: un solo RAG, cuota y modelo")
  void twoConcurrentRequestsConsumeOnce() throws Exception {
    // El RAG del primer pedido espera a que el segundo ya haya chocado con la reserva.
    when(rag.queryCohortContext(any(UUID.class), anyString(), anyInt()))
        .thenAnswer(
            invocation -> {
              long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
              while (log.claimAttempts.get() < 2 && System.nanoTime() < deadline) {
                Thread.onSpinWait();
              }
              return List.of(chunk());
            });
    int quotaBefore = remainingQuota();
    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      Future<Optional<AgentMentionService.Response>> first =
          pool.submit(() -> service.processMention(request("msg-race", COHORT), ACTOR));
      Future<Optional<AgentMentionService.Response>> second =
          pool.submit(() -> service.processMention(request("msg-race", COHORT), ACTOR));

      var a = first.get(10, TimeUnit.SECONDS).orElseThrow();
      var b = second.get(10, TimeUnit.SECONDS).orElseThrow();

      assertThat(log.claimAttempts.get()).isGreaterThanOrEqualTo(2);
      assertThat(a).isEqualTo(b);
      assertThat(a.status()).isEqualTo(AgentMentionService.STATUS_OK);
      assertThat(a.citations()).hasSize(1);
    } finally {
      pool.shutdownNow();
    }
    verify(rag, times(1)).queryCohortContext(any(UUID.class), anyString(), anyInt());
    verify(models, times(1)).invokeWithActor(eq(ModelFunction.AGENT), anyString(), anyString(), any(), any());
    assertThat(quotaBefore - remainingQuota()).isEqualTo(1);
    assertThat(log.rows).hasSize(1);
  }

  @Test
  @DisplayName("Un reintento de una abstención repite la abstención sin volver al RAG")
  void aRetriedAbstentionIsReplayedWithoutRag() {
    when(rag.queryCohortContext(any(UUID.class), anyString(), anyInt())).thenReturn(List.of());

    var first = service.processMention(request("msg-abs", COHORT), ACTOR);
    var second = service.processMention(request("msg-abs", COHORT), ACTOR);

    assertThat(second).isEqualTo(first);
    assertThat(second.orElseThrow().status())
        .isEqualTo(AgentMentionService.STATUS_BLOCKED_NO_SOURCE);
    verify(rag, times(1)).queryCohortContext(any(UUID.class), anyString(), anyInt());
    verify(models, never()).invokeWithActor(any(), anyString(), anyString(), any(), any());
  }

  @Test
  @DisplayName("El mismo message_id desde otra cohorte se procesa de cero")
  void theSameMessageIdFromAnotherCohortIsProcessedAgain() {
    when(rag.queryCohortContext(any(UUID.class), anyString(), anyInt()))
        .thenReturn(List.of(chunk()));

    service.processMention(request("msg-shared", COHORT), ACTOR);
    service.processMention(request("msg-shared", UUID.randomUUID().toString()), ACTOR);

    verify(rag, times(2)).queryCohortContext(any(UUID.class), anyString(), anyInt());
  }

  @Test
  @DisplayName("Si el primero no termina dentro de la espera, el segundo recibe 409 sin procesar")
  void aRequestThatWaitsTooLongGets409() throws Exception {
    service = serviceWaiting(Duration.ofMillis(50));
    CountDownLatch release = new CountDownLatch(1);
    when(rag.queryCohortContext(any(UUID.class), anyString(), anyInt()))
        .thenAnswer(
            invocation -> {
              release.await(5, TimeUnit.SECONDS);
              return List.of(chunk());
            });
    ExecutorService pool = Executors.newSingleThreadExecutor();
    try {
      Future<Optional<AgentMentionService.Response>> first =
          pool.submit(() -> service.processMention(request("msg-slow", COHORT), ACTOR));
      long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
      while (log.rows.get("msg-slow") == null && System.nanoTime() < deadline) {
        Thread.onSpinWait();
      }

      assertThatThrownBy(() -> service.processMention(request("msg-slow", COHORT), ACTOR))
          .isInstanceOfSatisfying(
              CodedException.class,
              e -> {
                assertThat(LlmErrorCode.statusOf(e)).isEqualTo(HttpStatus.CONFLICT);
                assertThat(e.code()).isEqualTo("LLM_AGENT_MENTION_IN_PROGRESS");
                assertThat(e.params()).containsEntry("messageId", "msg-slow");
              });

      release.countDown();
      assertThat(first.get(5, TimeUnit.SECONDS).orElseThrow().status())
          .isEqualTo(AgentMentionService.STATUS_OK);
    } finally {
      pool.shutdownNow();
    }
    verify(rag, times(1)).queryCohortContext(any(UUID.class), anyString(), anyInt());
  }

  @Test
  @DisplayName("Una falla inesperada libera la reserva: el reintento procesa de nuevo")
  void anUnexpectedFailureReleasesTheClaim() {
    when(rag.queryCohortContext(any(UUID.class), anyString(), anyInt()))
        .thenReturn(List.of(chunk()));
    when(models.invokeWithActor(eq(ModelFunction.AGENT), anyString(), anyString(), any(), any()))
        .thenThrow(new IllegalStateException("proveedor caído"))
        .thenReturn(new ModelInvocationResult("Una pila es LIFO.", "tok", "model-v1"));

    assertThatThrownBy(() -> service.processMention(request("msg-fail", COHORT), ACTOR))
        .isInstanceOf(IllegalStateException.class);
    assertThat(log.rows).doesNotContainKey("msg-fail");

    var retry = service.processMention(request("msg-fail", COHORT), ACTOR).orElseThrow();

    assertThat(retry.status()).isEqualTo(AgentMentionService.STATUS_OK);
    verify(models, times(2)).invokeWithActor(eq(ModelFunction.AGENT), anyString(), anyString(), any(), any());
  }

  @Test
  @DisplayName("Una mención cortada por cuota ayer se procesa hoy y su fila pasa a respondida")
  void aQuotaCutFromYesterdayIsProcessedToday() {
    when(rag.queryCohortContext(any(UUID.class), anyString(), anyInt()))
        .thenReturn(List.of(chunk()));
    var yesterday = OffsetDateTime.now(ZoneOffset.UTC).minusDays(1);
    log.rows.put(
        "msg-quota",
        new Row(
            new AgentMentionLogPort.Recorded(
                request("msg-quota", COHORT).cohortUuid(), "quota_exceeded", null, List.of(),
                yesterday)));

    var response = service.processMention(request("msg-quota", COHORT), ACTOR).orElseThrow();

    assertThat(response.status()).isEqualTo(AgentMentionService.STATUS_OK);
    assertThat(log.rows.get("msg-quota").recorded().outcome()).isEqualTo("answered");
  }

  @Test
  @DisplayName("storedResult no espera ni procesa: una reserva en curso da vacío")
  void storedResultIgnoresInProgressClaims() {
    log.claim(entry("msg-claimed"));

    assertThat(service.storedResult(request("msg-claimed", COHORT))).isEmpty();
    assertThat(service.storedResult(request("msg-nuevo", COHORT))).isEmpty();
  }

  @Test
  void storedResultWithoutALogIsAlwaysEmpty() {
    var withoutLog =
        new AgentMentionService(
            rag,
            models,
            moderation,
            new AgentMentionService.UsageTracking(quotas, null),
            new AgentMentionService.Guardrails(new AgentSelfMentionSanitizer(), guardrail),
            1000L);

    assertThat(withoutLog.storedResult(request("msg-x", COHORT))).isEmpty();
  }

  private static AgentMentionLogPort.Entry entry(String messageId) {
    var request = request(messageId, COHORT);
    return new AgentMentionLogPort.Entry(
        new AgentMentionLogPort.Mention(
            messageId, request.cohortUuid(), "th-1", "student", null, request.text()),
        AgentMentionLogPort.PROCESSING,
        null,
        List.of(),
        null,
        null);
  }

  /** @param recorded fila guardada */
  record Row(AgentMentionLogPort.Recorded recorded) { }

  /** Registro en memoria con la misma semántica que JdbcAgentMentionLog (reserva y upsert). */
  static final class InMemoryMentionLog implements AgentMentionLogPort {
    final Map<String, Row> rows = new ConcurrentHashMap<>();
    final AtomicInteger claimAttempts = new AtomicInteger();

    private static Row row(Entry entry, String outcome) {
      return new Row(
          new Recorded(
              entry.mention().courseCohortId(),
              outcome,
              entry.replyText(),
              entry.citations(),
              OffsetDateTime.now(ZoneOffset.UTC)));
    }

    @Override
    public synchronized void record(Entry entry) {
      Row current = rows.get(entry.mention().messageId());
      if (current == null || current.recorded().inProgress()) {
        rows.put(entry.mention().messageId(), row(entry, entry.outcome()));
      }
    }

    @Override
    public synchronized boolean claim(Entry pending) {
      claimAttempts.incrementAndGet();
      Row current = rows.get(pending.mention().messageId());
      boolean takeover =
          current != null
              && current.recorded().courseCohortId().equals(pending.mention().courseCohortId())
              && "quota_exceeded".equals(current.recorded().outcome())
              && current.recorded().recordedAt().toLocalDate()
                  .isBefore(OffsetDateTime.now(ZoneOffset.UTC).toLocalDate());
      if (current == null || takeover) {
        rows.put(pending.mention().messageId(), row(pending, PROCESSING));
        return true;
      }
      return false;
    }

    @Override
    public synchronized void release(String messageId) {
      Row current = rows.get(messageId);
      if (current != null && current.recorded().inProgress()) {
        rows.remove(messageId);
      }
    }

    @Override
    public int purgeOlderThan(OffsetDateTime cutoff, int batchSize) {
      return 0;
    }

    @Override
    public Optional<Recorded> find(String messageId) {
      return Optional.ofNullable(rows.get(messageId)).map(Row::recorded);
    }
  }
}

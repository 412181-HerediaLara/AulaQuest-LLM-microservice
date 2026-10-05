package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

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
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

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

  @BeforeEach
  void setUp() {
    rag = mock(RagQueryService.class);
    models = mock(ModelInvocationService.class);
    ModerationDecisionUseCase moderation = mock(ModerationDecisionUseCase.class);
    RagQueryGuardrail guardrail = mock(RagQueryGuardrail.class);
    when(guardrail.validate(anyString(), anyString()))
        .thenReturn(RagQueryGuardrail.ValidationResult.ok());
    when(moderation.decide(any()))
        .thenReturn(ModerationDecision.allow("m", "CLEAN", "mock", 5, "h"));
    when(models.invoke(eq(ModelFunction.TUTOR), anyString(), anyString(), any()))
        .thenReturn(new ModelInvocationResult("Una pila es LIFO.", "tok", "model-v1"));
    service =
        new AgentMentionService(
            rag,
            models,
            moderation,
            new AgentMentionService.UsageTracking(quotas, null, null, log),
            new AgentMentionService.Guardrails(new AgentSelfMentionSanitizer(), guardrail),
            1000L);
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
    // El RAG del primer pedido espera a que el segundo ya esté pidiendo el lock: la carrera es real.
    when(rag.queryCohortContext(any(UUID.class), anyString(), anyInt()))
        .thenAnswer(
            invocation -> {
              long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
              while (log.lockRequests.get() < 2 && System.nanoTime() < deadline) {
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

      assertThat(log.lockRequests).hasValue(2);
      assertThat(a).isEqualTo(b);
      assertThat(a.status()).isEqualTo(AgentMentionService.STATUS_OK);
      assertThat(a.citations()).hasSize(1);
    } finally {
      pool.shutdownNow();
    }
    verify(rag, times(1)).queryCohortContext(any(UUID.class), anyString(), anyInt());
    verify(models, times(1)).invoke(eq(ModelFunction.TUTOR), anyString(), anyString(), any());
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
    verify(models, never()).invoke(any(), anyString(), anyString(), any());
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

  /** Registro en memoria con un lock real por message_id, como el advisory lock de Postgres. */
  static final class InMemoryMentionLog implements AgentMentionLogPort {
    final Map<String, Entry> rows = new ConcurrentHashMap<>();
    final AtomicInteger lockRequests = new AtomicInteger();
    private final Map<String, ReentrantLock> locks = new ConcurrentHashMap<>();

    @Override
    public void record(Entry entry) {
      rows.putIfAbsent(entry.mention().messageId(), entry);
    }

    @Override
    public int purgeOlderThan(OffsetDateTime cutoff, int batchSize) {
      return 0;
    }

    @Override
    public Optional<Recorded> find(String messageId) {
      return Optional.ofNullable(rows.get(messageId))
          .map(
              e ->
                  new Recorded(
                      e.mention().courseCohortId(), e.outcome(), e.replyText(), e.citations()));
    }

    @Override
    public <T> T withMessageLock(String messageId, Supplier<T> work) {
      lockRequests.incrementAndGet();
      ReentrantLock lock = locks.computeIfAbsent(messageId, id -> new ReentrantLock());
      lock.lock();
      try {
        return work.get();
      } finally {
        lock.unlock();
      }
    }
  }
}

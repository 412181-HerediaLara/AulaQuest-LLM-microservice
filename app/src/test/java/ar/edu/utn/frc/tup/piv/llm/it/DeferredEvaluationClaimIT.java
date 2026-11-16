package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.DeferredEvaluationRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.DeferredEvaluationRepository.DeferredAttempt;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.DeferredEvaluationRepository.DeferredEvaluationEntry;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Cola de evaluaciones diferidas contra PostgreSQL real: reclamo atómico, reencolado de estados
 * terminales y agotamiento del presupuesto de reintentos.
 *
 * <p>Los tests unitarios de {@code DeferredEvaluationRepository} mockean el {@code JdbcTemplate} y no
 * pueden detectar fallos de SQL como un reclamo sin {@code SKIP LOCKED} o un {@code state} sin
 * resetear en el upsert. Por eso esta clase los cubre contra el motor real, con las migraciones de
 * Flyway aplicadas.
 */
class DeferredEvaluationClaimIT extends AbstractIntegrationIT {

  private static final Duration LEASE = Duration.ofMinutes(10);

  @Autowired DeferredEvaluationRepository deferred;
  @Autowired OrganizationScopeContext organizationScope;

  private final List<UUID> created = new ArrayList<>();
  private OrganizationScopeContext.Binding organizationBinding;

  @BeforeEach
  void bindTestOrganization() {
    organizationBinding = organizationScope.bindOrganization(TestOrganization.ID);
  }

  @AfterEach
  void cleanUp() {
    for (UUID attemptId : created) {
      jdbc.update("delete from llm.deferred_evaluation_failures where attempt_id = ?", attemptId);
      jdbc.update("delete from llm.deferred_evaluations where attempt_id = ?", attemptId);
    }
    created.clear();
    organizationBinding.close();
  }

  private DeferredAttempt attempt(UUID attemptId, UUID incidentId) {
    return new DeferredAttempt(
        attemptId,
        UUID.randomUUID(),
        UUID.randomUUID(),
        UUID.randomUUID(),
        json.createArrayNode().add("mensaje"),
        incidentId);
  }

  /** Encola una evaluación ya vencida, para que el reclamo no dependa del reloj. */
  private UUID enqueueDue(String reason) {
    UUID attemptId = UUID.randomUUID();
    created.add(attemptId);
    deferred.enqueue(attempt(attemptId, null), reason, Instant.now());
    makeDue(attemptId);
    return attemptId;
  }

  private void makeDue(UUID attemptId) {
    jdbc.update(
        "update llm.deferred_evaluations set next_retry_at = now() - interval '1 minute',"
            + " next_attempt_at = now() - interval '1 minute' where attempt_id = ?",
        attemptId);
  }

  private String stateOf(UUID attemptId) {
    return jdbc.queryForObject(
        "select state from llm.deferred_evaluations where attempt_id = ?", String.class, attemptId);
  }

  private List<UUID> idsOf(List<DeferredEvaluationEntry> entries) {
    return entries.stream().map(e -> e.attempt().attemptId()).toList();
  }

  @Test
  @DisplayName("el reclamo marca RUNNING y no vuelve a devolver la misma fila")
  void claimMarksRunningAndIsNotRepeatable() {
    UUID attemptId = enqueueDue("MODEL_UNAVAILABLE");

    assertThat(idsOf(deferred.claimDueRetries(10, LEASE))).contains(attemptId);
    assertThat(stateOf(attemptId)).isEqualTo("RUNNING");
    assertThat(idsOf(deferred.claimDueRetries(10, LEASE))).doesNotContain(attemptId);
  }

  @Test
  @DisplayName("dos workers concurrentes no reclaman la misma evaluación")
  void concurrentClaimsDoNotOverlap() throws Exception {
    Set<UUID> mine = new HashSet<>();
    for (int i = 0; i < 6; i++) {
      mine.add(enqueueDue("MODEL_UNAVAILABLE"));
    }
    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      Callable<List<UUID>> worker = () -> idsOf(deferred.claimDueRetries(6, LEASE));
      Future<List<UUID>> a = pool.submit(worker);
      Future<List<UUID>> b = pool.submit(worker);

      List<UUID> claimedByA = a.get().stream().filter(mine::contains).toList();
      List<UUID> claimedByB = b.get().stream().filter(mine::contains).toList();

      assertThat(java.util.Collections.disjoint(claimedByA, claimedByB)).isTrue();
      assertThat(
              Stream.concat(claimedByA.stream(), claimedByB.stream()).collect(Collectors.toSet()))
          .isEqualTo(mine);
    } finally {
      pool.shutdownNow();
    }
  }

  @Test
  @DisplayName("reencolar una evaluación COMPLETED la deja en DEFERRED con el contador en cero")
  void enqueueRearmsACompletedRow() {
    UUID attemptId = enqueueDue("MODEL_UNAVAILABLE");
    deferred.claimDueRetries(10, LEASE);
    deferred.markCompleted(attemptId);
    assertThat(stateOf(attemptId)).isEqualTo("COMPLETED");

    deferred.enqueue(attempt(attemptId, null), "MODEL_UNAVAILABLE", Instant.now());

    assertThat(stateOf(attemptId)).isEqualTo("DEFERRED");
    assertThat(
            jdbc.queryForObject(
                "select retry_count from llm.deferred_evaluations where attempt_id = ?",
                Integer.class,
                attemptId))
        .isZero();
  }

  @Test
  @DisplayName("el presupuesto de reintentos se consume y la fila termina en RETRY_EXHAUSTED")
  void retryBudgetIsConsumedAndExhausted() {
    UUID attemptId = enqueueDue("MODEL_UNAVAILABLE");
    jdbc.update("update llm.deferred_evaluations set max_retries = 2 where attempt_id = ?", attemptId);

    // Cada reclamo consume un reintento; recordRetryFailure solo decide si quedan más.
    deferred.claimDueRetries(10, LEASE);
    assertThat(deferred.recordRetryFailure(attemptId, "503", Instant.now())).isFalse();
    assertThat(stateOf(attemptId)).isEqualTo("DEFERRED");

    makeDue(attemptId);
    deferred.claimDueRetries(10, LEASE);
    assertThat(deferred.recordRetryFailure(attemptId, "503", Instant.now())).isTrue();
    assertThat(stateOf(attemptId)).isEqualTo("RETRY_EXHAUSTED");
  }

  @Test
  @DisplayName("una fila RUNNING con la lease vencida vuelve a la cola y una vigente no se toca")
  void onlyAnExpiredLeaseIsReleased() {
    UUID stale = enqueueDue("MODEL_UNAVAILABLE");
    UUID fresh = enqueueDue("MODEL_UNAVAILABLE");
    deferred.claimDueRetries(10, LEASE);
    jdbc.update(
        "update llm.deferred_evaluations set lease_until = now() - interval '1 hour'"
            + " where attempt_id = ?",
        stale);

    List<UUID> released = idsOf(deferred.releaseStaleRunning(Duration.ofMinutes(5)));

    assertThat(released).contains(stale).doesNotContain(fresh);
    assertThat(stateOf(stale)).isEqualTo("DEFERRED");
    assertThat(stateOf(fresh)).isEqualTo("RUNNING");
  }

  @Test
  @DisplayName("un crash con lease vencida se recupera desde el estado durable y registra el fallo")
  void crashedWorkerLeaseExpiresAndRetryFailureIsAudited() {
    UUID attemptId = enqueueDue("MODEL_UNAVAILABLE");
    DeferredEvaluationEntry claimed = deferred.claimDueRetries(1, LEASE).getFirst();
    assertThat(claimed.leaseId()).isNotNull();
    jdbc.update(
        "update llm.deferred_evaluations set lease_until = now() - interval '1 second'"
            + " where attempt_id = ?",
        attemptId);

    assertThat(idsOf(deferred.releaseStaleRunning(Duration.ofMinutes(5)))).contains(attemptId);
    assertThat(stateOf(attemptId)).isEqualTo("DEFERRED");
    assertThat(jdbc.queryForObject(
            "select lease_id is null from llm.deferred_evaluations where attempt_id = ?",
            Boolean.class,
            attemptId))
        .isTrue();
    assertThat(jdbc.queryForObject(
            "select count(*) from llm.deferred_evaluation_failures"
                + " where attempt_id = ? and reason_code = 'WORKER_LEASE_EXPIRED'",
            Integer.class,
            attemptId))
        .isEqualTo(1);
  }

  @Test
  @DisplayName("el fallo de cada intento queda auditado en la tabla de fallos")
  void failedAttemptIsRecordedInHistory() {
    UUID attemptId = enqueueDue("MODEL_UNAVAILABLE");
    deferred.claimDueRetries(1, LEASE);

    assertThat(deferred.recordRetryFailure(attemptId, "RETRY_FAILED", Instant.now().plusSeconds(60)))
        .isFalse();
    assertThat(jdbc.queryForObject(
            "select count(*) from llm.deferred_evaluation_failures where attempt_id = ?",
            Integer.class,
            attemptId))
        .isEqualTo(1);
  }

  @Test
  @DisplayName("V130 repara la columna de error y conserva políticas con reintentos positivos")
  void resilienceSchemaIsActivatedAndPolicyIsPositive() {
    assertThat(jdbc.queryForObject(
            "select count(*) from information_schema.columns where table_schema = 'llm'"
                + " and table_name = 'evaluator_incidents' and column_name = 'error_details'",
            Integer.class))
        .isEqualTo(1);
    assertThat(jdbc.queryForObject(
            "select max_retries from llm.deferred_evaluation_policies"
                + " where organization_id = ? and evaluation_kind = 'AI_USAGE' and effective_to is null",
            Integer.class,
            TestOrganization.ID))
        .isPositive();
  }

  @Test
  @DisplayName("completar borra la transcripción y una segunda vez no hace nada")
  void markCompletedClearsTheTranscriptAndIsIdempotent() {
    UUID attemptId = enqueueDue("MODEL_UNAVAILABLE");

    deferred.markCompleted(attemptId);

    assertThat(
            jdbc.queryForObject(
                "select transcript is null from llm.deferred_evaluations where attempt_id = ?",
                Boolean.class,
                attemptId))
        .isTrue();
    assertThat(deferred.markCompleted(attemptId)).isEmpty();
  }
}

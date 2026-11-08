package ar.edu.utn.frc.tup.piv.llm.it;

import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.GatewayBudgetRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GatewayBudgetPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GatewayBudgetPort.ReservationRequest;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GatewayBudgetPort.Usage;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayBudget;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.BudgetExceededException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EvaluatorUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.gateway.BudgetReservation;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Pruebas de integración y concurrencia para GatewayBudgetRepository sobre PostgreSQL real.
 * Cubre:
 * - Políticas activas requeridas (EVALUATOR_UNAVAILABLE en ausencia de política).
 * - Exclusión de reservas concurrentes (advisory lock transaccional sin sobregiro).
 * - Restricción de una corrida activa por cohorte / docente.
 * - Idempotencia por corrida de calibración.
 * - Ciclo de vida: reserve -> consume / release -> reconciliación de holds expirados.
 */
class GatewayBudgetConcurrencyIT extends AbstractIntegrationIT {

  @Autowired
  private GatewayBudgetRepository budgetRepository;

  @Autowired
  private GatewayBudget operationalBudget;

  private final List<UUID> createdReservations = new ArrayList<>();
  private final List<UUID> createdPolicies = new ArrayList<>();

  @BeforeEach
  void setUpPolicies() {
    cleanUp();
  }

  @AfterEach
  void tearDown() {
    cleanUp();
  }

  private void cleanUp() {
    jdbc.update("delete from llm.gateway_budget_reservations where function_key in ('EVALUATOR', 'TUTOR')");
    jdbc.update("delete from llm.gateway_budget_policies where function_key in ('EVALUATOR', 'TUTOR')");
    createdReservations.clear();
    createdPolicies.clear();
  }

  private UUID insertPolicy(String function, long maxCalls, long maxTokens, double maxCost) {
    UUID policyId = UUID.randomUUID();
    createdPolicies.add(policyId);
    jdbc.update(
        "insert into llm.gateway_budget_policies "
            + "(organization_id, policy_id, function_key, period_kind, max_calls, max_tokens, max_cost_usd, reason) "
            + "values ('a0000000-0000-4000-8000-000000000001'::uuid, ?, ?, 'UTC_DAY', ?, ?, ?, 'IT Policy')",
        policyId, function, maxCalls, maxTokens, maxCost);
    return policyId;
  }

  @Test
  @DisplayName("falla con EvaluatorUnavailableException si una función sin tope por defecto no tiene política (M5: EVALUATOR lo toma de la configuración)")
  void failsWhenNoPolicyPresent() {
    ReservationRequest request = new ReservationRequest(
        ModelFunction.TUTOR,
        null,
        null,
        UUID.randomUUID(),
        1,
        1000L,
        0.01,
        null,
        "req-no-policy",
        "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01");

    assertThatThrownBy(() -> budgetRepository.reserve(request))
        .isInstanceOf(EvaluatorUnavailableException.class)
        .hasMessageContaining("no existe política vigente");
  }

  @Test
  @DisplayName("versiona una política y conserva motivo y autor de auditoría")
  void policyChangesAreVersionedAndAudited() {
    insertPolicy("EVALUATOR", 100, 100000L, 100.0);
    UUID actor = UUID.randomUUID();
    var change = new GatewayBudgetPort.BudgetPolicyChange("EVALUATOR",
        new GatewayBudgetPort.BudgetPolicyLimits(1000L, 2_000_000L, new java.math.BigDecimal("20.00")),
        new GatewayBudgetPort.BudgetPolicyChangeAudit(actor, "Ajuste aprobado"),
        new GatewayBudgetPort.BudgetPolicyTrace("req-policy", "trace-policy"));
    var version = budgetRepository.savePolicy(change);

    assertThat(version.dates().effectiveTo()).isNull();
    assertThat(version.audit().changedByUserId()).isEqualTo(actor);
    assertThat(version.audit().reason()).isEqualTo("Ajuste aprobado");
    assertThat(jdbc.queryForObject("select count(*) from llm.gateway_budget_policies "
        + "where function_key='EVALUATOR' and effective_to is null", Integer.class)).isEqualTo(1);
    assertThat(jdbc.queryForObject("select reason from llm.gateway_budget_policies where policy_id=?",
        String.class, version.policyId())).isEqualTo("Ajuste aprobado");
  }

  @Test
  @DisplayName("La política guardada por HTTP se aplica al presupuesto operativo del tutor")
  void administratorPolicyAppliesToTheOperationalTutorBudget() throws Exception {
    insertPolicy("TUTOR", 5000, 200_000, 10.0);

    var version = body(mvc.perform(put("/api/llm/admin/gateway/budget-policies/TUTOR")
        .header("X-Principal-Type", "user")
        .header("X-User-Id", TEACHER.toString())
        .header("X-User-Roles", "ADMIN")
        .header("X-Request-Id", UUID.randomUUID().toString())
        .header("traceparent", "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01")
        .contentType("application/json")
        .content("""
            {
              "max_calls": 0,
              "max_tokens": 200000,
              "max_cost_usd": 10,
              "reason": "Bloqueo de consumo en la prueba de integración"
            }
            """)).andExpect(status().isOk()));

    assertThat(version.path("max_calls").asLong(-1)).isZero();
    assertThat(operationalBudget.snapshot(ModelFunction.TUTOR).limit().maxCalls()).isZero();
    assertThatThrownBy(() -> operationalBudget.check(ModelFunction.TUTOR))
        .isInstanceOf(BudgetExceededException.class);
  }

  @Test
  @DisplayName("PostgreSQL mantiene los índices únicos que respaldan reservas y reintentos")
  void reservationUniqueIndexesExistInTheMigratedSchema() {
    List<String> indexes = jdbc.queryForList(
        "select indexname from pg_indexes where schemaname = 'llm' and indexname in "
            + "('gateway_budget_one_run_per_user_uq', 'gateway_budget_one_run_per_cohort_uq', "
            + "'gateway_budget_run_idempotency_uq') and indexdef ilike 'create unique index%'",
        String.class);

    assertThat(indexes).containsExactlyInAnyOrder(
        "gateway_budget_one_run_per_user_uq",
        "gateway_budget_one_run_per_cohort_uq",
        "gateway_budget_run_idempotency_uq");
  }

  @Test
  @DisplayName("admite reservas concurrentes hasta el límite exacto sin sobregiro")
  void concurrentReservationsDoNotExceedAggregateLimit() throws Exception {
    int maxCalls = 10;
    insertPolicy("EVALUATOR", maxCalls, 100000L, 100.0);

    int threadCount = 20;
    ExecutorService executor = Executors.newFixedThreadPool(threadCount);
    List<Callable<Boolean>> tasks = new ArrayList<>();
    AtomicInteger successes = new AtomicInteger();
    AtomicInteger rejections = new AtomicInteger();

    for (int i = 0; i < threadCount; i++) {
      tasks.add(() -> {
        try {
          UUID cohortId = UUID.randomUUID(); // Cohorte distinta para cada hilo
          ReservationRequest req = new ReservationRequest(
              ModelFunction.EVALUATOR,
              null,
              null,
              cohortId,
              1,
              1000L,
              0.01,
              null,
              "req-" + UUID.randomUUID(),
              "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01");
          try (var bound = organizationScope.bindOrganization(TestOrganization.ID)) {
            budgetRepository.reserve(req);
          }
          successes.incrementAndGet();
          return true;
        } catch (BudgetExceededException exceeded) {
          rejections.incrementAndGet();
          return false;
        }
      });
    }

    List<Future<Boolean>> futures = executor.invokeAll(tasks);
    for (Future<Boolean> f : futures) {
      f.get();
    }
    executor.shutdown();

    assertThat(successes.get()).isEqualTo(maxCalls);
    assertThat(rejections.get()).isEqualTo(threadCount - maxCalls);

    Integer heldCount = jdbc.queryForObject(
        "select count(*) from llm.gateway_budget_reservations where function_key = 'EVALUATOR' and status = 'HELD'",
        Integer.class);
    assertThat(heldCount).isEqualTo(maxCalls);
  }

  @Test
  @DisplayName("rechaza segunda corrida activa para la misma cohorte bajo V72 índice parcial")
  void rejectsConcurrentRunWithSameCohort() {
    insertPolicy("EVALUATOR", 100, 100000L, 100.0);
    UUID cohortId = UUID.randomUUID();

    ReservationRequest first = new ReservationRequest(
        ModelFunction.EVALUATOR,
        null,
        null,
        cohortId,
        1,
        1000L,
        0.01,
        null,
        "req-1",
        "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01");
    BudgetReservation firstRes = budgetRepository.reserve(first);
    assertThat(firstRes.status()).isEqualTo(BudgetReservation.Status.HELD);

    ReservationRequest second = new ReservationRequest(
        ModelFunction.EVALUATOR,
        null,
        null,
        cohortId,
        1,
        1000L,
        0.01,
        null,
        "req-2",
        "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01");

    assertThatThrownBy(() -> budgetRepository.reserve(second))
        .isInstanceOf(BudgetExceededException.class)
        .hasMessageContaining("Ya existe una corrida activa para el sujeto");
  }

  @Test
  @DisplayName("rechaza segunda corrida activa para el mismo docente cuando owner_user_id está presente")
  void rejectsConcurrentRunWithSameOwnerUser() {
    insertPolicy("EVALUATOR", 100, 100000L, 100.0);
    UUID teacherId = UUID.randomUUID();
    UUID cohort1 = UUID.randomUUID();
    UUID cohort2 = UUID.randomUUID();

    ReservationRequest first = new ReservationRequest(
        ModelFunction.EVALUATOR,
        teacherId,
        null,
        cohort1,
        1,
        1000L,
        0.01,
        null,
        "req-1",
        "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01");
    budgetRepository.reserve(first);

    ReservationRequest second = new ReservationRequest(
        ModelFunction.EVALUATOR,
        teacherId,
        null,
        cohort2,
        1,
        1000L,
        0.01,
        null,
        "req-2",
        "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01");

    assertThatThrownBy(() -> budgetRepository.reserve(second))
        .isInstanceOf(BudgetExceededException.class)
        .hasMessageContaining("Ya existe una corrida activa para el sujeto");
  }

  @Test
  @DisplayName("reserva es idempotente si se repite con el mismo calibrationRunId")
  void reservationIsIdempotentByCalibrationRunId() {
    insertPolicy("EVALUATOR", 100, 100000L, 100.0);
    UUID runId = UUID.randomUUID();
    UUID cohortId = UUID.randomUUID();

    ReservationRequest request = new ReservationRequest(
        ModelFunction.EVALUATOR,
        null,
        runId,
        cohortId,
        1,
        1000L,
        0.01,
        null,
        "req-run",
        "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01");

    BudgetReservation res1 = budgetRepository.reserve(request);
    BudgetReservation res2 = budgetRepository.reserve(request);

    assertThat(res1.reservationId()).isEqualTo(res2.reservationId());
    assertThat(res2.calibrationRunId()).isEqualTo(runId);
  }

  @Test
  @DisplayName("reintenta una corrida re-reservando tras release, pero no tras consumo")
  void runCanReserveAgainAfterReleaseButConsumedReservationRemainsTerminal() {
    insertPolicy("EVALUATOR", 100, 100000L, 100.0);
    UUID runId = UUID.randomUUID();
    ReservationRequest request = new ReservationRequest(
        ModelFunction.EVALUATOR, null, runId, UUID.randomUUID(), 1, 1000L, 0.01,
        null, "req-run-retry", "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01");

    BudgetReservation first = budgetRepository.reserve(request);
    budgetRepository.release(first.reservationId());
    BudgetReservation retried = budgetRepository.reserve(request);
    assertThat(retried.status()).isEqualTo(BudgetReservation.Status.HELD);
    assertThat(retried.reservationId()).isNotEqualTo(first.reservationId());

    budgetRepository.consume(retried.reservationId(), new Usage(1, 850L, 0.008));
    BudgetReservation completed = budgetRepository.reserve(request);
    assertThat(completed.status()).isEqualTo(BudgetReservation.Status.CONSUMED);
    assertThat(completed.reservationId()).isEqualTo(retried.reservationId());

    UUID expiredRunId = UUID.randomUUID();
    ReservationRequest expiringRequest = new ReservationRequest(
        ModelFunction.EVALUATOR, null, expiredRunId, UUID.randomUUID(), 1, 1000L, 0.01,
        Instant.now().minusSeconds(60), "req-expired-run", request.traceparent());
    BudgetReservation expiring = budgetRepository.reserve(expiringRequest);
    budgetRepository.expireHeldReservations();
    ReservationRequest freshLeaseRequest = new ReservationRequest(
        ModelFunction.EVALUATOR, null, expiredRunId, expiringRequest.courseCohortId(), 1,
        1000L, 0.01, null, "req-expired-run-retry", request.traceparent());
    BudgetReservation afterExpiration = budgetRepository.reserve(freshLeaseRequest);
    assertThat(afterExpiration.status()).isEqualTo(BudgetReservation.Status.HELD);
    assertThat(afterExpiration.reservationId()).isNotEqualTo(expiring.reservationId());
  }

  @Test
  @DisplayName("consume libera el hold y actualiza el saldo real")
  void consumeTransitionsHeldToConsumed() {
    insertPolicy("EVALUATOR", 100, 100000L, 100.0);
    UUID cohortId = UUID.randomUUID();

    ReservationRequest request = new ReservationRequest(
        ModelFunction.EVALUATOR,
        null,
        null,
        cohortId,
        1,
        1000L,
        0.01,
        null,
        "req-c",
        "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01");

    BudgetReservation held = budgetRepository.reserve(request);
    assertThat(held.status()).isEqualTo(BudgetReservation.Status.HELD);

    Optional<BudgetReservation> consumed = budgetRepository.consume(
        held.reservationId(), new Usage(1, 850L, 0.008));

    assertThat(consumed).isPresent();
    assertThat(consumed.get().status()).isEqualTo(BudgetReservation.Status.CONSUMED);

    // Repetir consume es idempotente y no altera el estado
    Optional<BudgetReservation> repeat = budgetRepository.consume(
        held.reservationId(), new Usage(1, 850L, 0.008));
    assertThat(repeat).isPresent();
    assertThat(repeat.get().status()).isEqualTo(BudgetReservation.Status.CONSUMED);
  }

  @Test
  @DisplayName("release libera el hold idempotentemente permitiendo nueva corrida")
  void releaseFreesHeldReservation() {
    insertPolicy("EVALUATOR", 100, 100000L, 100.0);
    UUID cohortId = UUID.randomUUID();

    ReservationRequest request = new ReservationRequest(
        ModelFunction.EVALUATOR,
        null,
        null,
        cohortId,
        1,
        1000L,
        0.01,
        null,
        "req-r",
        "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01");

    BudgetReservation held = budgetRepository.reserve(request);
    Optional<BudgetReservation> released = budgetRepository.release(held.reservationId());

    assertThat(released).isPresent();
    assertThat(released.get().status()).isEqualTo(BudgetReservation.Status.RELEASED);

    // Ahora la cohorte puede iniciar una nueva corrida sin conflicto
    BudgetReservation nextHold = budgetRepository.reserve(request);
    assertThat(nextHold.status()).isEqualTo(BudgetReservation.Status.HELD);
    assertThat(nextHold.reservationId()).isNotEqualTo(held.reservationId());
  }

  @Test
  @DisplayName("expireHeldReservations concilia holds con lease vencido")
  void expiresHeldReservationsWithExpiredLease() {
    insertPolicy("EVALUATOR", 100, 100000L, 100.0);
    UUID cohortId = UUID.randomUUID();
    Instant leaseUntil = Instant.now().minusSeconds(60).truncatedTo(ChronoUnit.MICROS);

    ReservationRequest request = new ReservationRequest(
        ModelFunction.EVALUATOR,
        null,
        null,
        cohortId,
        1,
        1000L,
        0.01,
        leaseUntil,
        "req-exp",
        "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01");

    BudgetReservation held = budgetRepository.reserve(request);
    assertThat(held.leaseUntil()).isEqualTo(leaseUntil);

    int expiredCount = budgetRepository.expireHeldReservations();
    assertThat(expiredCount).isGreaterThanOrEqualTo(1);

    String status = jdbc.queryForObject(
        "select status from llm.gateway_budget_reservations where reservation_id = ?",
        String.class, held.reservationId());
    assertThat(status).isEqualTo("EXPIRED");
  }
}

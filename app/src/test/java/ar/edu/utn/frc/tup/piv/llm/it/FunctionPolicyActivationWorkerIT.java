package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseFunctionPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionPolicyHistoryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.application.worker.FunctionPolicyActivationWorker;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.CourseFunctionPolicyException;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionAvailabilityPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionMode;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionPolicyHistoryEntry;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.PendingModeChange;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.PolicyHistoryAction;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Worker de activación contra PostgreSQL real: aplica lo vencido, deja lo demás y no repite bajo concurrencia. */
class FunctionPolicyActivationWorkerIT extends AbstractIntegrationIT {
  private static final UUID ADMIN = UUID.fromString("b0000000-0000-4000-8000-00000000000b");
  private static final Instant NOW = Instant.now().truncatedTo(ChronoUnit.MILLIS);

  @Autowired private FunctionPolicyActivationWorker worker;
  @Autowired private FunctionPolicyPort policies;
  @Autowired private FunctionPolicyHistoryPort history;
  @Autowired private CourseFunctionPolicyPort coursePolicies;

  /** Crea en su propia organización una política con un cambio programado para {@code effectiveAt}. */
  private FunctionAvailabilityPolicy scheduled(UUID org, ModelFunction function, FunctionMode mode,
      Instant effectiveAt) {
    try (var ignored = organizationScope.bindOrganization(org)) {
      var saved = policies.save(FunctionAvailabilityPolicy.defaultFor(org, function));
      return policies.schedulePending(org, function, new PendingModeChange(mode, effectiveAt, ADMIN,
          NOW.minus(8, ChronoUnit.DAYS)), saved.version());
    }
  }

  private FunctionAvailabilityPolicy read(UUID org, ModelFunction function) {
    try (var ignored = organizationScope.bindOrganization(org)) {
      return policies.find(org, function).orElseThrow();
    }
  }

  private List<FunctionPolicyHistoryEntry> applied(UUID org, ModelFunction function) {
    try (var ignored = organizationScope.bindOrganization(org)) {
      return history.list(org, function).stream().filter(e -> e.action() == PolicyHistoryAction.APPLIED).toList();
    }
  }

  @Test
  void aDuePendingIsAppliedAndAFuturePendingIsLeftUntouched() {
    UUID org = UUID.randomUUID();
    var due = scheduled(org, ModelFunction.TUTOR, FunctionMode.OFF, NOW.minus(1, ChronoUnit.MINUTES));
    var future = scheduled(org, ModelFunction.EVALUATOR, FunctionMode.TEACHER_KEY_ONLY, NOW.plus(2, ChronoUnit.DAYS));

    worker.applyDue();

    var after = read(org, ModelFunction.TUTOR);
    assertThat(after.mode()).as("modo nuevo").isEqualTo(FunctionMode.OFF);
    assertThat(after.pending()).as("sin pendiente").isNull();
    assertThat(after.version()).as("versión +1").isEqualTo(due.version() + 1);
    assertThat(jdbc.queryForObject("select count(*) from llm.function_availability_policy where organization_id=?"
        + " and function='tutor' and pending_mode is null and pending_effective_at is null"
        + " and pending_requested_by is null and pending_requested_at is null", Integer.class, org))
        .as("la fila sigue y los pending_* están vacíos").isEqualTo(1);
    assertThat(applied(org, ModelFunction.TUTOR)).as("APPLIED en el historial").singleElement().satisfies(e -> {
      assertThat(e.previousMode()).as("anterior").isEqualTo(FunctionMode.ORGANIZATION);
      assertThat(e.newMode()).as("nuevo").isEqualTo(FunctionMode.OFF);
      assertThat(e.effectiveAt()).as("fecha efectiva").isEqualTo(due.pending().effectiveAt());
      assertThat(e.actor()).as("lo aplicó el sistema").isNull();
    });

    assertThat(read(org, ModelFunction.EVALUATOR)).as("el no vencido no se toca").isEqualTo(future);
    assertThat(applied(org, ModelFunction.EVALUATOR)).as("sin APPLIED").isEmpty();

    worker.applyDue();
    assertThat(read(org, ModelFunction.TUTOR).version()).as("segunda pasada no repite").isEqualTo(after.version());
    assertThat(applied(org, ModelFunction.TUTOR)).as("un solo APPLIED").hasSize(1);
  }

  @Test
  void aScheduledTeacherFallbackActivatesEvenIfTheOrganizationNoLongerHasAModel() {
    UUID org = UUID.randomUUID();
    scheduled(org, ModelFunction.EVALUATOR, FunctionMode.TEACHER_KEY_ONLY, NOW.minus(1, ChronoUnit.MINUTES));

    worker.applyDue();

    var after = read(org, ModelFunction.EVALUATOR);
    assertThat(after.mode()).isEqualTo(FunctionMode.TEACHER_KEY_ONLY);
    assertThat(after.pending()).isNull();
    assertThat(after.fallbackToOrganization()).isTrue();
    assertThat(applied(org, ModelFunction.EVALUATOR)).hasSize(1);
  }

  @Test
  void aDueScheduledCourseRemovalSoftDeletesAndRecordsTheCourseInHistory() {
    UUID org = UUID.randomUUID();
    UUID course = UUID.randomUUID();
    jdbc.update("insert into llm.course_organizations(course_id,organization_id) values (?,?)", course, org);
    try (var ignored = organizationScope.bindOrganization(org)) {
      policies.save(new FunctionAvailabilityPolicy(org, ModelFunction.TUTOR, FunctionMode.OFF,
          true, null, null, 72, null, 0, ADMIN, NOW));
      FunctionAvailabilityPolicy initial = new FunctionAvailabilityPolicy(org, ModelFunction.TUTOR,
          FunctionMode.TEACHER_KEY_ONLY,
          true, null, null, 72, null, 0, ADMIN, NOW);
      CourseFunctionPolicyException saved = coursePolicies.save(course, initial, 0);
      coursePolicies.schedule(new CourseFunctionPolicyPort.Schedule(course, saved.policy(),
          new PendingModeChange(FunctionMode.TEACHER_KEY_ONLY, NOW.minus(1, ChronoUnit.MINUTES), ADMIN,
              NOW.minus(2, ChronoUnit.MINUTES)), true, saved.policy().version()));
      history.append(new FunctionPolicyHistoryEntry(org, ModelFunction.TUTOR, PolicyHistoryAction.SCHEDULED,
          FunctionMode.TEACHER_KEY_ONLY, FunctionMode.TEACHER_KEY_ONLY, true, null, null, 72,
          NOW.minus(1, ChronoUnit.MINUTES), ADMIN, "requested reason", null, course));
      assertThat(policies.findCourseAt(org, course, ModelFunction.TUTOR, NOW.minus(2, ChronoUnit.MINUTES)))
          .isPresent();
      assertThat(policies.findCourseAt(org, course, ModelFunction.TUTOR, NOW)).isEmpty();
    }

    worker.applyDue();

    CourseFunctionPolicyException removed;
    try (var ignored = organizationScope.bindOrganization(org)) {
      removed = coursePolicies.findAny(org, course, ModelFunction.TUTOR).orElseThrow();
    }
    assertThat(removed.active()).isFalse();
    assertThat(removed.policy().mode()).isEqualTo(FunctionMode.TEACHER_KEY_ONLY);
    assertThat(removed.pendingRemoval()).isFalse();
    assertThat(removed.policy().version()).isEqualTo(3);
    assertThat(jdbc.queryForObject("select count(*) from llm.function_availability_policy_history"
        + " where organization_id=? and course_cohort_id=? and function='tutor' and action='REMOVED'",
        Integer.class, org, course)).isEqualTo(1);
    try (var ignored = organizationScope.bindOrganization(org)) {
      assertThat(history.listCourse(org, ModelFunction.TUTOR, course)).last().satisfies(entry -> {
        assertThat(entry.newMode()).isEqualTo(FunctionMode.OFF);
        assertThat(entry.reason()).isEqualTo("requested reason");
      });
    }
  }

  @Test
  void twoConcurrentRunsApplyEachRowOnlyOnce() throws Exception {
    List<UUID> orgs = new ArrayList<>();
    for (int i = 0; i < 6; i++) {
      UUID org = UUID.randomUUID();
      orgs.add(org);
      scheduled(org, ModelFunction.MODERATOR, FunctionMode.TEACHER_KEY_ONLY, NOW.minus(1, ChronoUnit.HOURS));
    }
    CyclicBarrier start = new CyclicBarrier(2);
    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      List<Future<?>> runs = new ArrayList<>();
      for (int i = 0; i < 2; i++) {
        runs.add(pool.submit(() -> {
          start.await();
          worker.applyDue();
          return null;
        }));
      }
      for (Future<?> run : runs) {
        run.get();
      }
    } finally {
      pool.shutdownNow();
    }

    for (UUID org : orgs) {
      assertThat(read(org, ModelFunction.MODERATOR).version()).as("versión: save, schedule y un solo apply")
          .isEqualTo(3);
      assertThat(read(org, ModelFunction.MODERATOR).mode()).as("modo").isEqualTo(FunctionMode.TEACHER_KEY_ONLY);
      assertThat(applied(org, ModelFunction.MODERATOR)).as("una sola vez").hasSize(1);
    }
  }
}

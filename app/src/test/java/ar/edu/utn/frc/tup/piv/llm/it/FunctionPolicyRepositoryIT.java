package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionPolicyHistoryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseFunctionPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FallbackCapPeriod;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionAvailabilityPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionMode;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionPolicyConflictException;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionPolicyHistoryEntry;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.PendingModeChange;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.PolicyHistoryAction;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;

/** M2 contra la base real: versión optimista, cambio programado que no borra la fila e historial en orden. */
class FunctionPolicyRepositoryIT extends AbstractIntegrationIT {
  private static final UUID ADMIN = UUID.fromString("b0000000-0000-4000-8000-00000000000b");
  private static final Instant NOW = Instant.now().truncatedTo(ChronoUnit.MILLIS);

  @Autowired private FunctionPolicyPort policies;
  @Autowired private FunctionPolicyHistoryPort history;
  @Autowired private CourseFunctionPolicyPort coursePolicies;

  private UUID org;
  private OrganizationScopeContext.Binding binding;

  /** Cada test es una organización nueva, enlazada como en un request, para no compartir filas. */
  @BeforeEach
  void bindAFreshOrganization() {
    org = UUID.randomUUID();
    binding = organizationScope.bindOrganization(org);
  }

  @AfterEach
  void releaseTheOrganization() {
    binding.close();
  }

  private static FunctionAvailabilityPolicy changed(FunctionAvailabilityPolicy base, FunctionMode mode) {
    return new FunctionAvailabilityPolicy(base.organizationId(), base.function(), mode, base.fallbackToOrganization(),
        base.fallbackCapUsd(), base.fallbackCapPeriod(), base.aiHoldHours(), base.pending(), base.version(), ADMIN,
        null);
  }

  @Test
  void duplicateScheduledCourseInsertIsAConflict() {
    var policy = changed(FunctionAvailabilityPolicy.defaultFor(org, ModelFunction.TUTOR), FunctionMode.ORGANIZATION);
    var pending = new PendingModeChange(FunctionMode.OFF, NOW.plus(1, ChronoUnit.DAYS), ADMIN, NOW);
    var command = new CourseFunctionPolicyPort.Schedule(UUID.randomUUID(), policy, pending, false, 0);
    coursePolicies.schedule(command);
    assertThatThrownBy(() -> coursePolicies.schedule(command)).isInstanceOf(FunctionPolicyConflictException.class);
  }

  @Test
  void saveInsertsThenUpdatesAndAStaleVersionIsAConflict() {
    var fresh = FunctionAvailabilityPolicy.defaultFor(org, ModelFunction.TUTOR);
    assertThat(policies.find(org, ModelFunction.TUTOR)).as("sin fila rige el default").isEmpty();

    var first = policies.save(changed(fresh, FunctionMode.TEACHER_KEY_ONLY));
    assertThat(first.version()).as("primera versión").isEqualTo(1);
    assertThat(first.mode()).as("modo guardado").isEqualTo(FunctionMode.TEACHER_KEY_ONLY);
    assertThat(first.updatedBy()).as("quién").isEqualTo(ADMIN);
    assertThat(first.updatedAt()).as("cuándo").isNotNull();

    assertThatThrownBy(() -> policies.save(changed(fresh, FunctionMode.OFF)))
        .as("insertar de nuevo con versión 0").isInstanceOf(FunctionPolicyConflictException.class);

    var capped = new FunctionAvailabilityPolicy(org, ModelFunction.TUTOR, FunctionMode.OFF, true,
        new BigDecimal("12.5000"), FallbackCapPeriod.WEEK, 48, null, first.version(), ADMIN, null);
    var second = policies.save(capped);
    assertThat(second.version()).as("segunda versión").isEqualTo(2);
    assertThat(second.fallbackCapUsd()).as("tope").isEqualByComparingTo("12.5");
    assertThat(second.fallbackCapPeriod()).as("período").isEqualTo(FallbackCapPeriod.WEEK);
    assertThat(second.aiHoldHours()).as("retención").isEqualTo(48);

    assertThatThrownBy(() -> policies.save(changed(first, FunctionMode.ORGANIZATION)))
        .as("escribir con la versión vieja").isInstanceOf(FunctionPolicyConflictException.class);
    assertThat(policies.find(org, ModelFunction.TUTOR).orElseThrow().mode()).as("la vieja no pisó")
        .isEqualTo(FunctionMode.OFF);
  }

  @Test
  void findAllListsOnlyTheOrganizationsOwnPoliciesAndAgentKeepsItsOwnMode() {
    policies.save(FunctionAvailabilityPolicy.defaultFor(org, ModelFunction.AGENT));
    policies.save(FunctionAvailabilityPolicy.defaultFor(org, ModelFunction.EMBEDDING));
    try (var other = organizationScope.bindOrganization(UUID.randomUUID())) {
      policies.save(FunctionAvailabilityPolicy.defaultFor(organizationScope.requireOrganizationId(),
          ModelFunction.TUTOR));
    }

    var all = policies.findAll(org);

    assertThat(all).as("solo las de la organización").extracting(FunctionAvailabilityPolicy::function)
        .containsExactly(ModelFunction.AGENT, ModelFunction.EMBEDDING);
    assertThat(all.get(0).mode()).as("AGENT con modo propio").isEqualTo(FunctionMode.ORGANIZATION);
  }

  @Test
  void schedulePendingAndClearPendingKeepTheRowAndBumpTheVersion() {
    var saved = policies.save(FunctionAvailabilityPolicy.defaultFor(org, ModelFunction.MODERATOR));
    var pending = new PendingModeChange(FunctionMode.OFF, NOW.plus(7, ChronoUnit.DAYS), ADMIN, NOW);

    var scheduled = policies.schedulePending(org, ModelFunction.MODERATOR, pending, saved.version());
    assertThat(scheduled.pending()).as("pendiente guardado").isEqualTo(pending);
    assertThat(scheduled.mode()).as("el modo vigente no cambia").isEqualTo(FunctionMode.ORGANIZATION);
    assertThat(scheduled.version()).as("versión").isEqualTo(saved.version() + 1);

    assertThatThrownBy(() -> policies.schedulePending(org, ModelFunction.MODERATOR, pending, saved.version()))
        .as("schedulePending con versión vieja").isInstanceOf(FunctionPolicyConflictException.class);

    var cleared = policies.clearPending(org, ModelFunction.MODERATOR, ADMIN, scheduled.version());
    assertThat(cleared.pending()).as("sin pendiente").isNull();
    assertThat(cleared.version()).as("versión tras limpiar").isEqualTo(scheduled.version() + 1);
    assertThat(jdbc.queryForObject("select count(*) from llm.function_availability_policy where organization_id=?"
        + " and function='moderator' and pending_mode is null and pending_effective_at is null"
        + " and pending_requested_by is null and pending_requested_at is null", Integer.class, org))
        .as("la fila sigue y los pending_* están vacíos").isEqualTo(1);
    assertThatThrownBy(() -> policies.clearPending(org, ModelFunction.MODERATOR, ADMIN, scheduled.version()))
        .as("clearPending con versión vieja").isInstanceOf(FunctionPolicyConflictException.class);
  }

  @Test
  void schedulePendingOnAFunctionWithoutARowCreatesItWithTheDefaultAndThePendingChange() {
    var pending = new PendingModeChange(FunctionMode.TEACHER_KEY_ONLY, NOW.plus(7, ChronoUnit.DAYS), ADMIN, NOW);

    var created = policies.schedulePending(org, ModelFunction.GENERATOR, pending, 0);

    assertThat(created.version()).as("primera versión").isEqualTo(1);
    assertThat(created.mode()).as("default").isEqualTo(FunctionMode.ORGANIZATION);
    assertThat(created.fallbackToOrganization()).as("GENERATOR sin respaldo").isFalse();
    assertThat(created.pending()).as("pendiente").isEqualTo(pending);
    assertThat(created.effectiveAt(NOW)).as("hoy rige el default").hasValue(FunctionMode.ORGANIZATION);
    assertThat(created.effectiveAt(NOW.plus(8, ChronoUnit.DAYS))).as("vencido, rige el pendiente")
        .hasValue(FunctionMode.TEACHER_KEY_ONLY);
    assertThatThrownBy(() -> policies.schedulePending(org, ModelFunction.GENERATOR, pending, 0))
        .as("la fila ya existe").isInstanceOf(FunctionPolicyConflictException.class);
  }

  @Test
  void anotherOrganizationsScopeCannotReadOrWriteThePolicy() {
    try (var ignored = organizationScope.bindOrganization(UUID.randomUUID())) {
      assertThatThrownBy(() -> policies.find(org, ModelFunction.TUTOR)).as("lectura ajena")
          .isInstanceOf(RuntimeException.class);
      assertThatThrownBy(() -> policies.save(FunctionAvailabilityPolicy.defaultFor(org, ModelFunction.TUTOR)))
          .as("escritura ajena").isInstanceOf(RuntimeException.class);
    }
    assertThat(policies.find(org, ModelFunction.TUTOR)).as("nada se escribió").isEmpty();
  }

  @Test
  void historyComesBackInOrderPerFunctionAndNeverChanges() {
    Instant at = NOW.minus(1, ChronoUnit.HOURS);
    history.append(entry(org, ModelFunction.TUTOR, PolicyHistoryAction.SCHEDULED, "uno", at));
    history.append(entry(org, ModelFunction.EVALUATOR, PolicyHistoryAction.CHANGED, "otra función", null));
    history.append(entry(org, ModelFunction.TUTOR, PolicyHistoryAction.CANCELLED, "dos", at.minusSeconds(60)));
    history.append(entry(org, ModelFunction.TUTOR, PolicyHistoryAction.APPLIED, "tres", null));

    List<FunctionPolicyHistoryEntry> tutor = history.list(org, ModelFunction.TUTOR);

    assertThat(tutor).as("en orden de inserción").extracting(FunctionPolicyHistoryEntry::reason)
        .containsExactly("uno", "dos", "tres");
    assertThat(tutor).as("acciones").extracting(FunctionPolicyHistoryEntry::action)
        .containsExactly(PolicyHistoryAction.SCHEDULED, PolicyHistoryAction.CANCELLED, PolicyHistoryAction.APPLIED);
    assertThat(tutor.get(0)).as("campos guardados").satisfies(e -> {
      assertThat(e.previousMode()).as("anterior").isEqualTo(FunctionMode.ORGANIZATION);
      assertThat(e.newMode()).as("nuevo").isEqualTo(FunctionMode.OFF);
      assertThat(e.fallbackCapUsd()).as("tope").isEqualByComparingTo("3");
      assertThat(e.fallbackCapPeriod()).as("período").isEqualTo(FallbackCapPeriod.COURSE);
      assertThat(e.effectiveAt()).as("efectiva").isEqualTo(NOW);
      assertThat(e.actor()).as("actor").isEqualTo(ADMIN);
      assertThat(e.at()).as("hora dada").isEqualTo(at);
    });
    assertThat(tutor.get(2).at()).as("sin hora la fija la base").isNotNull();
    assertThat(history.list(org, ModelFunction.EVALUATOR)).as("la otra función").hasSize(1);
    try (var other = organizationScope.bindOrganization(UUID.randomUUID())) {
      assertThat(history.list(organizationScope.requireOrganizationId(), ModelFunction.TUTOR))
          .as("otra organización").isEmpty();
    }
    assertThatThrownBy(() -> jdbc.update("update llm.function_availability_policy_history set reason='x'"
        + " where organization_id=?", org)).as("UPDATE").isInstanceOf(DataAccessException.class);
    assertThatThrownBy(() -> jdbc.update("delete from llm.function_availability_policy_history"
        + " where organization_id=?", org)).as("DELETE").isInstanceOf(DataAccessException.class);
  }

  private static FunctionPolicyHistoryEntry entry(UUID organization, ModelFunction function, PolicyHistoryAction action,
      String reason, Instant at) {
    return new FunctionPolicyHistoryEntry(organization, function, action, FunctionMode.ORGANIZATION, FunctionMode.OFF, true,
        new BigDecimal("3"), FallbackCapPeriod.COURSE, 72, NOW, ADMIN, reason, at, null);
  }
}

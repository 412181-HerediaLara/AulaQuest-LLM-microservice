package ar.edu.utn.frc.tup.piv.llm.application.service.policy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.FunctionModelConfiguration;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionPolicyHistoryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionPolicyImpactPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionPolicyAdminService.Change;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.FunctionModelNotAssignedException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FallbackCapPeriod;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionAvailabilityPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionMode;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionPolicyConflictException;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionPolicyHistoryEntry;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.PendingModeChange;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.PolicyHistoryAction;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Reglas del admin sobre la política de cada función, con puertos en memoria que respetan la versión. */
class FunctionPolicyAdminServiceTest {
  private static final Instant NOW = Instant.parse("2026-11-10T12:00:00Z");
  private static final UUID ORG = UUID.fromString("a0000000-0000-4000-8000-000000000001");
  private static final UUID ADMIN = UUID.fromString("b0000000-0000-4000-8000-00000000000b");

  private final MemoryPolicies policies = new MemoryPolicies();
  private final MemoryHistory history = new MemoryHistory();
  private final MemoryImpacts impacts = new MemoryImpacts();
  private final MemoryConfigs configs = new MemoryConfigs();
  private final MemoryChains chains = new MemoryChains();
  private final FunctionPolicyAdminService service = new FunctionPolicyAdminService(policies, history, impacts,
      Clock.fixed(NOW, ZoneOffset.UTC), new FunctionPolicyAvailabilityPorts(configs, chains,
          new ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext()));

  FunctionPolicyAdminServiceTest() {
    chains.map.put(ModelFunction.TUTOR,
        new ModelCandidateChainPort.RuntimeChain(ModelFunction.TUTOR, true, List.of()));
  }

  private static Change change(FunctionMode mode, Instant at) {
    return new Change(mode, at, true, null, null, null, false, "motivo");
  }

  private static void assertCode(Throwable thrown, String code) {
    assertThat(thrown).as("falla codificada").isInstanceOf(CodedException.class);
    assertThat(((CodedException) thrown).code()).as("código").isEqualTo(code);
  }

  @Test
  void listGivesOneEntryPerFunctionWithTheDefaultWhereThereIsNoRow() {
    service.change(ORG, ModelFunction.TUTOR, change(FunctionMode.ORGANIZATION, null), ADMIN, null);

    var views = service.list(ORG);

    assertThat(views).as("sin moderación social").extracting(v -> v.policy().function().name())
        .doesNotContain("SOCIAL_MODERATION", "SOCIAL_MODERATION_QUEUE", "SOCIAL_MODERATION_BATCH")
        .hasSize(ModelFunction.values().length - 3);
    assertThat(views.stream().filter(v -> v.policy().function() == ModelFunction.TUTOR).findFirst().orElseThrow()
        .defaulted()).as("TUTOR tiene fila").isFalse();
    var generator = views.stream().filter(v -> v.policy().function() == ModelFunction.GENERATOR).findFirst()
        .orElseThrow();
    assertThat(generator.defaulted()).as("GENERATOR sin fila").isTrue();
    assertThat(generator.policy().fallbackToOrganization()).as("el generator no cae").isFalse();
    assertThat(views.stream().filter(v -> v.policy().function() == ModelFunction.AGENT).findFirst().orElseThrow()
        .policy().mode()).as("AGENT con modo propio por defecto").isEqualTo(FunctionMode.ORGANIZATION);
  }

  @Test
  void organizationModeAppliesNowAndTheDateIsIgnored() {
    var view = service.change(ORG, ModelFunction.TUTOR,
        change(FunctionMode.ORGANIZATION, NOW.plus(Duration.ofDays(3))), ADMIN, null);

    assertThat(view.policy().mode()).isEqualTo(FunctionMode.ORGANIZATION);
    assertThat(view.policy().pending()).as("sin pendiente").isNull();
    assertThat(history.entries).extracting(FunctionPolicyHistoryEntry::action).containsExactly(
        PolicyHistoryAction.CHANGED);
    assertThat(history.entries.getFirst().effectiveAt()).as("rige ya").isEqualTo(NOW);
  }

  @Test
  void offWithoutDateIsPendingInSevenDaysAndKeepsTheCurrentMode() {
    var view = service.change(ORG, ModelFunction.TUTOR, change(FunctionMode.OFF, null), ADMIN, null);

    assertThat(view.policy().mode()).as("el modo vigente no cambia").isEqualTo(FunctionMode.ORGANIZATION);
    assertThat(view.policy().pending().mode()).isEqualTo(FunctionMode.OFF);
    assertThat(view.policy().pending().effectiveAt()).as("+7 días").isEqualTo(NOW.plus(Duration.ofDays(7)));
    assertThat(view.policy().pending().requestedBy()).isEqualTo(ADMIN);
    assertThat(history.entries).extracting(FunctionPolicyHistoryEntry::action)
        .containsExactly(PolicyHistoryAction.SCHEDULED);
    assertThat(history.entries.getFirst().newMode()).isEqualTo(FunctionMode.OFF);
  }

  @Test
  void aFutureDateIsKeptAndAPastDateAppliesNow() {
    Instant future = NOW.plus(Duration.ofDays(30));
    var scheduled = service.change(ORG, ModelFunction.TUTOR, change(FunctionMode.TEACHER_KEY_ONLY, future),
        ADMIN, null);
    assertThat(scheduled.policy().pending().effectiveAt()).isEqualTo(future);

    var applied = service.change(ORG, ModelFunction.EVALUATOR,
        change(FunctionMode.OFF, NOW.minus(Duration.ofDays(1))), ADMIN, null);

    assertThat(applied.policy().mode()).as("fecha pasada: rige ya").isEqualTo(FunctionMode.OFF);
    assertThat(applied.policy().pending()).isNull();
    assertThat(history.entries.getLast().action()).isEqualTo(PolicyHistoryAction.CHANGED);
  }

  @Test
  void aScheduledChangeKeepsTheFallbackInForceAndSchedulesTheRequestedOne() {
    var body = new Change(FunctionMode.TEACHER_KEY_ONLY, null, true, new BigDecimal("12.5"), FallbackCapPeriod.MONTH,
        24, false, "tope");

    var view = service.change(ORG, ModelFunction.TUTOR, body, ADMIN, null);

    assertThat(view.policy().fallbackToOrganization()).as("rige el respaldo de antes").isTrue();
    assertThat(view.policy().fallbackCapUsd()).as("sin tope hasta la fecha").isNull();
    assertThat(view.policy().pending().fallback().toOrganization()).isTrue();
    assertThat(view.policy().pending().fallback().capUsd()).isEqualByComparingTo("12.5");
    assertThat(view.policy().pending().fallback().capPeriod()).isEqualTo(FallbackCapPeriod.MONTH);
    assertThat(view.policy().aiHoldHours()).as("la retención se guarda en el acto").isEqualTo(24);
    assertThat(view.policy().version()).as("save + schedule").isEqualTo(2);
  }

  @Test
  void theScheduledEntryLogsTheRequestedFallbackAndCancellingDiscardsIt() {
    var body = new Change(FunctionMode.TEACHER_KEY_ONLY, null, false, null, null, null, false, "sin respaldo");
    service.change(ORG, ModelFunction.TUTOR, body, ADMIN, null);

    var scheduled = history.entries.getLast();
    assertThat(scheduled.action()).isEqualTo(PolicyHistoryAction.SCHEDULED);
    assertThat(scheduled.fallbackToOrganization()).as("el respaldo pedido, no el vigente").isFalse();

    var view = service.cancelPending(ORG, ModelFunction.TUTOR, ADMIN, "no");

    assertThat(view.policy().pending()).isNull();
    assertThat(view.policy().fallbackToOrganization()).as("el respaldo vigente no cambió").isTrue();
  }

  @Test
  void aNewScheduledChangeReplacesTheScheduledFallback() {
    service.change(ORG, ModelFunction.TUTOR, new Change(FunctionMode.TEACHER_KEY_ONLY, null, true,
        new BigDecimal("4"), FallbackCapPeriod.WEEK, null, false, "uno"), ADMIN, null);

    var view = service.change(ORG, ModelFunction.TUTOR, new Change(FunctionMode.TEACHER_KEY_ONLY, null, false, null,
        null, null, false, "dos"), ADMIN, null);

    assertThat(view.policy().pending().fallback().toOrganization()).isFalse();
    assertThat(view.policy().pending().fallback().capUsd()).isNull();
    assertThat(view.policy().fallbackToOrganization()).as("rige el de antes").isTrue();
  }

  @Test
  void anInvalidScheduledCapIsRejectedAndNothingIsSaved() {
    var capWithoutFallback = new Change(FunctionMode.TEACHER_KEY_ONLY, null, false, new BigDecimal("4"),
        FallbackCapPeriod.WEEK, null, false, "mal");

    assertCode(org.assertj.core.api.Assertions.catchThrowable(
        () -> service.change(ORG, ModelFunction.TUTOR, capWithoutFallback, ADMIN, null)),
        CatalogCodes.LLM_FUNCTION_POLICY_INVALID);
    assertThat(policies.find(ORG, ModelFunction.TUTOR)).isEmpty();
    assertThat(history.entries).isEmpty();
  }

  @Test
  void anImmediateChangeStillSavesTheFallbackNow() {
    var view = service.change(ORG, ModelFunction.TUTOR, new Change(FunctionMode.TEACHER_KEY_ONLY, NOW, false, null,
        null, null, false, "ya"), ADMIN, null);

    assertThat(view.policy().mode()).isEqualTo(FunctionMode.TEACHER_KEY_ONLY);
    assertThat(view.policy().fallbackToOrganization()).isFalse();
    assertThat(view.policy().pending()).isNull();
  }

  @Test
  void anOmittedRetentionKeepsTheCurrentOne() {
    service.change(ORG, ModelFunction.TUTOR, new Change(FunctionMode.ORGANIZATION, null, true, null, null, 10,
        false, "uno"), ADMIN, null);

    var view = service.change(ORG, ModelFunction.TUTOR, change(FunctionMode.ORGANIZATION, null), ADMIN, null);

    assertThat(view.policy().aiHoldHours()).isEqualTo(10);
  }

  @Test
  void movingTheModeratorOutOfOrganizationNeedsTheDependentsAcknowledged() {
    for (FunctionMode mode : List.of(FunctionMode.TEACHER_KEY_ONLY, FunctionMode.OFF)) {
      assertThatThrownBy(() -> service.change(ORG, ModelFunction.MODERATOR, change(mode, null), ADMIN, null))
          .satisfies(t -> assertCode(t, "LLM_FUNCTION_POLICY_DEPENDENTS_UNACKNOWLEDGED"));
    }
    assertThat(policies.rows).as("no se guardó nada").isEmpty();
    assertThat(history.entries).isEmpty();

    var acknowledged = service.change(ORG, ModelFunction.MODERATOR, new Change(FunctionMode.OFF, null, true, null,
        null, null, true, "ok"), ADMIN, null);
    assertThat(acknowledged.policy().pending().mode()).isEqualTo(FunctionMode.OFF);

    var back = service.change(ORG, ModelFunction.MODERATOR, change(FunctionMode.ORGANIZATION, null), ADMIN, null);
    assertThat(back.policy().mode()).as("volver a ORGANIZATION no pide confirmación").isEqualTo(
        FunctionMode.ORGANIZATION);
  }

  @Test
  void invalidRequestsAreRejectedWithTheirOwnCode() {
    List<Map.Entry<ModelFunction, Change>> invalid = List.of(
        Map.entry(ModelFunction.AGENT, change(null, null)),
        Map.entry(ModelFunction.SOCIAL_MODERATION, change(FunctionMode.OFF, null)),
        Map.entry(ModelFunction.SOCIAL_MODERATION_BATCH, change(FunctionMode.ORGANIZATION, null)),
        Map.entry(ModelFunction.TUTOR, change(null, null)),
        Map.entry(ModelFunction.TUTOR, new Change(FunctionMode.ORGANIZATION, null, true, null, null, null, false,
            " ")),
        Map.entry(ModelFunction.TUTOR, new Change(FunctionMode.ORGANIZATION, null, true, null, null, null, false,
            "x".repeat(501))),
        Map.entry(ModelFunction.TUTOR, new Change(FunctionMode.ORGANIZATION, null, true, new BigDecimal("5"), null,
            null, false, "tope sin período")),
        Map.entry(ModelFunction.TUTOR, new Change(FunctionMode.ORGANIZATION, null, true, null,
            FallbackCapPeriod.WEEK, null, false, "período sin tope")),
        Map.entry(ModelFunction.TUTOR, new Change(FunctionMode.ORGANIZATION, null, false, new BigDecimal("5"),
            FallbackCapPeriod.WEEK, null, false, "tope sin respaldo")),
        Map.entry(ModelFunction.TUTOR, new Change(FunctionMode.ORGANIZATION, null, true, BigDecimal.ZERO,
            FallbackCapPeriod.WEEK, null, false, "tope cero")),
        Map.entry(ModelFunction.TUTOR, new Change(FunctionMode.ORGANIZATION, null, true, new BigDecimal("-1"),
            FallbackCapPeriod.WEEK, null, false, "tope negativo")),
        Map.entry(ModelFunction.TUTOR, new Change(FunctionMode.ORGANIZATION, null, true, new BigDecimal("1E+9"),
            FallbackCapPeriod.WEEK, null, false, "tope enorme")),
        Map.entry(ModelFunction.TUTOR, new Change(FunctionMode.ORGANIZATION, null, true, new BigDecimal("1.00001"),
            FallbackCapPeriod.WEEK, null, false, "demasiados decimales")),
        Map.entry(ModelFunction.TUTOR, new Change(FunctionMode.ORGANIZATION, null, true, null, null, 0, false,
            "retención cero")),
        Map.entry(ModelFunction.TUTOR, new Change(FunctionMode.ORGANIZATION, null, true, null, null, 8761, false,
            "retención enorme")));
    for (var entry : invalid) {
      assertThatThrownBy(() -> service.change(ORG, entry.getKey(), entry.getValue(), ADMIN, null))
          .as(entry.getKey() + " / " + entry.getValue().reason())
          .satisfies(t -> assertCode(t, "LLM_FUNCTION_POLICY_INVALID"));
    }
    assertThat(policies.rows).as("ningún inválido guardó").isEmpty();
  }

  @Test
  void aStaleIfMatchIsAConflictAndAMatchingOneWorks() {
    service.change(ORG, ModelFunction.TUTOR, change(FunctionMode.ORGANIZATION, null), ADMIN, null);

    assertThatThrownBy(() -> service.change(ORG, ModelFunction.TUTOR, change(FunctionMode.OFF, null), ADMIN, 0))
        .satisfies(t -> assertCode(t, "CONFLICT"));
    var ok = service.change(ORG, ModelFunction.TUTOR, change(FunctionMode.ORGANIZATION, null), ADMIN, 1);
    assertThat(ok.policy().version()).isEqualTo(2);
  }

  @Test
  void aRaceLostAtTheStoreIsAConflictToo() {
    policies.failNextSave = true;

    assertThatThrownBy(() -> service.change(ORG, ModelFunction.TUTOR, change(FunctionMode.ORGANIZATION, null),
        ADMIN, null)).satisfies(t -> assertCode(t, "CONFLICT"));
  }

  @Test
  void anImmediateChangeSupersedesAPendingOne() {
    service.change(ORG, ModelFunction.TUTOR, change(FunctionMode.OFF, null), ADMIN, null);

    var view = service.change(ORG, ModelFunction.TUTOR, change(FunctionMode.ORGANIZATION, null), ADMIN, null);

    assertThat(view.policy().pending()).as("el pendiente no queda para flipear después").isNull();
    assertThat(history.entries).extracting(FunctionPolicyHistoryEntry::action).containsExactly(
        PolicyHistoryAction.SCHEDULED, PolicyHistoryAction.CANCELLED, PolicyHistoryAction.CHANGED);
    assertThat(history.entries.get(1).reason()).startsWith("Reemplazado por un cambio nuevo: ");
    assertThat(history.entries.get(1).newMode()).as("el cancelado").isEqualTo(FunctionMode.OFF);
  }

  @Test
  void aNewScheduleReplacesThePendingOneAndLeavesTheTrace() {
    service.change(ORG, ModelFunction.TUTOR, change(FunctionMode.OFF, null), ADMIN, null);

    var view = service.change(ORG, ModelFunction.TUTOR, new Change(FunctionMode.TEACHER_KEY_ONLY, null, true, null,
        null, null, false, "y".repeat(500)), ADMIN, null);

    assertThat(view.policy().pending().mode()).isEqualTo(FunctionMode.TEACHER_KEY_ONLY);
    assertThat(history.entries).extracting(FunctionPolicyHistoryEntry::action).containsExactly(
        PolicyHistoryAction.SCHEDULED, PolicyHistoryAction.CANCELLED, PolicyHistoryAction.SCHEDULED);
    assertThat(history.entries.get(1).reason()).as("recortado al máximo").hasSize(
        FunctionPolicyHistoryEntry.MAX_REASON_LENGTH);
  }

  @Test
  void cancelPendingClearsItKeepsTheRowAndLogsCancelled() {
    service.change(ORG, ModelFunction.TUTOR, change(FunctionMode.OFF, null), ADMIN, null);

    var view = service.cancelPending(ORG, ModelFunction.TUTOR, ADMIN, "  me arrepentí ");

    assertThat(view.policy().pending()).isNull();
    assertThat(policies.rows).as("la fila sigue").containsKey(ModelFunction.TUTOR);
    var cancelled = history.entries.getLast();
    assertThat(cancelled.action()).isEqualTo(PolicyHistoryAction.CANCELLED);
    assertThat(cancelled.newMode()).as("el cambio cancelado").isEqualTo(FunctionMode.OFF);
    assertThat(cancelled.reason()).isEqualTo("me arrepentí");
    assertThat(cancelled.actor()).isEqualTo(ADMIN);
    assertThat(cancelled.effectiveAt()).isEqualTo(NOW.plus(Duration.ofDays(7)));
  }

  @Test
  void cancelPendingWithoutReasonUsesTheDefaultOne() {
    service.change(ORG, ModelFunction.TUTOR, change(FunctionMode.OFF, null), ADMIN, null);

    service.cancelPending(ORG, ModelFunction.TUTOR, ADMIN, null);

    assertThat(history.entries.getLast().reason()).isEqualTo(FunctionPolicyAdminService.DEFAULT_CANCEL_REASON);
  }

  @Test
  void cancelPendingRefusesWhatIsNotCancellable() {
    assertThatThrownBy(() -> service.cancelPending(ORG, ModelFunction.TUTOR, ADMIN, null))
        .as("sin fila").satisfies(t -> assertCode(t, "CONFLICT"));
    service.change(ORG, ModelFunction.TUTOR, change(FunctionMode.ORGANIZATION, null), ADMIN, null);
    assertThatThrownBy(() -> service.cancelPending(ORG, ModelFunction.TUTOR, ADMIN, null))
        .as("fila sin pendiente").satisfies(t -> assertCode(t, "CONFLICT"));
    policies.rows.put(ModelFunction.EVALUATOR, withPending(ModelFunction.EVALUATOR, NOW.minusSeconds(1)));
    assertThatThrownBy(() -> service.cancelPending(ORG, ModelFunction.EVALUATOR, ADMIN, null))
        .as("ya rige").satisfies(t -> assertCode(t, "CONFLICT"));
    service.change(ORG, ModelFunction.GENERATOR, change(FunctionMode.OFF, null), ADMIN, null);
    assertThatThrownBy(() -> service.cancelPending(ORG, ModelFunction.GENERATOR, ADMIN, "z".repeat(501)))
        .as("motivo largo").satisfies(t -> assertCode(t, "LLM_FUNCTION_POLICY_INVALID"));
    assertThatThrownBy(() -> service.cancelPending(ORG, ModelFunction.SOCIAL_MODERATION, ADMIN, null))
        .as("moderación social").satisfies(t -> assertCode(t, "LLM_FUNCTION_POLICY_INVALID"));
  }

  @Test
  void cancelPendingLosingTheRaceIsAConflict() {
    service.change(ORG, ModelFunction.TUTOR, change(FunctionMode.OFF, null), ADMIN, null);
    policies.failNextClear = true;

    assertThatThrownBy(() -> service.cancelPending(ORG, ModelFunction.TUTOR, ADMIN, null))
        .satisfies(t -> assertCode(t, "CONFLICT"));
    assertThat(history.entries).as("sin CANCELLED si no se limpió").extracting(
        FunctionPolicyHistoryEntry::action).containsExactly(PolicyHistoryAction.SCHEDULED);
  }

  @Test
  void historyComesNewestFirst() {
    service.change(ORG, ModelFunction.TUTOR, change(FunctionMode.OFF, null), ADMIN, null);
    service.cancelPending(ORG, ModelFunction.TUTOR, ADMIN, null);

    assertThat(service.history(ORG, ModelFunction.TUTOR)).extracting(FunctionPolicyHistoryEntry::action)
        .containsExactly(PolicyHistoryAction.CANCELLED, PolicyHistoryAction.SCHEDULED);
    assertThatThrownBy(() -> service.history(ORG, ModelFunction.SOCIAL_MODERATION_QUEUE))
        .satisfies(t -> assertCode(t, "LLM_FUNCTION_POLICY_INVALID"));
  }

  @Test
  void impactOfTheModeratorCountsCoursesWithoutTutorAndTheDependents() {
    impacts.courses = 10;
    impacts.coursesWithKey = 3;
    impacts.keys = 4;

    var off = service.impact(ORG, ModelFunction.MODERATOR, FunctionMode.OFF);
    assertThat(off.coursesAffected()).as("OFF apaga hasta con key").isEqualTo(10);
    assertThat(off.coursesWithoutTutor()).isEqualTo(10);
    assertThat(off.teacherKeysAffected()).as("las keys dejan de usarse").isEqualTo(4);
    assertThat(off.dependents()).extracting(FunctionPolicyAdminService.Dependent::function)
        .containsExactly(ModelFunction.TUTOR, ModelFunction.AGENT);

    var only = service.impact(ORG, ModelFunction.MODERATOR, FunctionMode.TEACHER_KEY_ONLY);
    assertThat(only.coursesAffected()).as("solo los cursos sin key").isEqualTo(7);
    assertThat(only.coursesWithoutTutor()).isEqualTo(7);
    assertThat(only.teacherKeysAffected()).as("las keys siguen sirviendo").isZero();
  }

  @Test
  void impactOfOtherFunctionsHasNoTutorOrDependentsAndTheSameModeAffectsNothing() {
    impacts.courses = 5;

    var evaluator = service.impact(ORG, ModelFunction.EVALUATOR, FunctionMode.OFF);
    assertThat(evaluator.coursesAffected()).isEqualTo(5);
    assertThat(evaluator.coursesWithoutTutor()).isNull();
    assertThat(evaluator.dependents()).isEmpty();

    var organization = service.impact(ORG, ModelFunction.EVALUATOR, FunctionMode.ORGANIZATION);
    assertThat(organization.coursesAffected()).as("ya está en ORGANIZATION").isZero();

    var moderatorSame = service.impact(ORG, ModelFunction.MODERATOR, FunctionMode.ORGANIZATION);
    assertThat(moderatorSame.coursesWithoutTutor()).as("sin cambio, nadie queda sin tutor").isZero();
    assertThat(moderatorSame.dependents()).extracting(FunctionPolicyAdminService.Dependent::courses)
        .containsExactly(0, 0);
  }

  @Test
  void impactGoingBackToOrganizationReachesTheCoursesWithoutAKeyAndBlocksNobody() {
    impacts.courses = 8;
    impacts.coursesWithKey = 2;
    policies.rows.put(ModelFunction.MODERATOR, new FunctionAvailabilityPolicy(ORG, ModelFunction.MODERATOR,
        FunctionMode.OFF, true, null, null, 72, null, 1, ADMIN, NOW));

    var back = service.impact(ORG, ModelFunction.MODERATOR, FunctionMode.ORGANIZATION);

    assertThat(back.coursesAffected()).isEqualTo(6);
    assertThat(back.coursesWithoutTutor()).isZero();
  }

  @Test
  void impactUsesTheModeThatRulesTodayIncludingADuePendingOne() {
    impacts.courses = 4;
    policies.rows.put(ModelFunction.EVALUATOR, withPending(ModelFunction.EVALUATOR, NOW.minusSeconds(5)));

    var impact = service.impact(ORG, ModelFunction.EVALUATOR, FunctionMode.OFF);

    assertThat(impact.coursesAffected()).as("ya rige OFF por el pendiente vencido").isZero();
  }

  @Test
  void impactAcceptsTheAgentAndRefusesSocialModeration() {
    impacts.courses = 6;
    impacts.coursesWithKey = 2;
    impacts.keys = 3;

    var off = service.impact(ORG, ModelFunction.AGENT, FunctionMode.OFF);
    assertThat(off.coursesAffected()).as("OFF apaga al agente en todos sus cursos").isEqualTo(6);
    assertThat(off.teacherKeysAffected()).isEqualTo(3);
    assertThat(off.coursesWithoutTutor()).as("apagar al agente no deja a nadie sin tutor").isNull();
    assertThat(off.dependents()).as("nadie depende del agente").isEmpty();
    assertThat(service.impact(ORG, ModelFunction.AGENT, FunctionMode.TEACHER_KEY_ONLY).coursesAffected())
        .as("la key del docente para agent existe: el modo es válido").isEqualTo(4);
    assertThatThrownBy(() -> service.impact(ORG, ModelFunction.SOCIAL_MODERATION, FunctionMode.OFF))
        .satisfies(t -> assertCode(t, "LLM_FUNCTION_POLICY_INVALID"));
  }

  @Test
  void theAgentHasItsOwnModeAndChangingTheTutorNoLongerChangesIt() {
    var agent = service.change(ORG, ModelFunction.AGENT,
        new Change(FunctionMode.TEACHER_KEY_ONLY, NOW, false, null, null, null, false, "motivo"), ADMIN, null);
    assertThat(agent.policy().mode()).as("antes se rechazaba: AGENT heredaba del TUTOR")
        .isEqualTo(FunctionMode.TEACHER_KEY_ONLY);

    service.change(ORG, ModelFunction.TUTOR, change(FunctionMode.OFF, NOW), ADMIN, null);

    assertThat(policies.rows.get(ModelFunction.TUTOR).mode()).isEqualTo(FunctionMode.OFF);
    assertThat(policies.rows.get(ModelFunction.AGENT).mode()).as("el modo del agente no sigue al del tutor")
        .isEqualTo(FunctionMode.TEACHER_KEY_ONLY);

    service.change(ORG, ModelFunction.AGENT, change(FunctionMode.OFF, NOW), ADMIN, null);
    service.change(ORG, ModelFunction.TUTOR, change(FunctionMode.ORGANIZATION, null), ADMIN, null);

    assertThat(policies.rows.get(ModelFunction.AGENT).mode()).as("apagar al agente no apaga al tutor, ni al revés")
        .isEqualTo(FunctionMode.OFF);
    assertThat(policies.rows.get(ModelFunction.TUTOR).mode()).isEqualTo(FunctionMode.ORGANIZATION);
    assertThat(service.history(ORG, ModelFunction.AGENT)).as("historial propio").hasSize(2);
  }

  private static FunctionAvailabilityPolicy withPending(ModelFunction function, Instant effectiveAt) {
    return new FunctionAvailabilityPolicy(ORG, function, FunctionMode.ORGANIZATION, true, null, null, 72,
        new PendingModeChange(FunctionMode.OFF, effectiveAt, ADMIN, NOW.minusSeconds(100)), 1, ADMIN, NOW);
  }

  /** Puerto en memoria con las mismas reglas de versión que el repositorio JDBC. */
  private static final class MemoryPolicies implements FunctionPolicyPort {
    final Map<ModelFunction, FunctionAvailabilityPolicy> rows = new HashMap<>();
    boolean failNextSave;
    boolean failNextClear;

    @Override
    public Optional<FunctionAvailabilityPolicy> find(UUID organizationId, ModelFunction function) {
      return Optional.ofNullable(rows.get(function));
    }

    @Override
    public List<FunctionAvailabilityPolicy> findAll(UUID organizationId) {
      return new ArrayList<>(rows.values());
    }

    @Override
    public FunctionAvailabilityPolicy save(FunctionAvailabilityPolicy policy) {
      expect(!failNextSave, policy.function(), policy.version());
      failNextSave = false;
      var existing = rows.get(policy.function());
      expect((existing == null ? 0 : existing.version()) == policy.version(), policy.function(), policy.version());
      return store(policy.organizationId(), policy.function(), policy.mode(), policy, existing == null ? null
          : existing.pending(), policy.version() + 1);
    }

    @Override
    public FunctionAvailabilityPolicy schedulePending(UUID organizationId, ModelFunction function,
        PendingModeChange pending, int expectedVersion) {
      var existing = rows.get(function);
      expect((existing == null ? 0 : existing.version()) == expectedVersion, function, expectedVersion);
      var base = existing == null ? FunctionAvailabilityPolicy.defaultFor(organizationId, function) : existing;
      return store(organizationId, function, base.mode(), base, pending, expectedVersion + 1);
    }

    @Override
    public FunctionAvailabilityPolicy clearPending(UUID organizationId, ModelFunction function, UUID actor,
        int expectedVersion) {
      expect(!failNextClear, function, expectedVersion);
      failNextClear = false;
      var existing = rows.get(function);
      expect(existing != null && existing.version() == expectedVersion, function, expectedVersion);
      return store(organizationId, function, existing.mode(), existing, null, expectedVersion + 1);
    }

    // L5: el worker de activación toma y aplica lo vencido; el admin no lo usa.
    @Override
    public Optional<FunctionAvailabilityPolicy> lockNextDue(Instant now) {
      return rows.values().stream().filter(p -> p.pending() != null && p.pending().isDue(now)).findFirst();
    }

    @Override
    public FunctionAvailabilityPolicy applyPending(UUID organizationId, ModelFunction function,
        int expectedVersion) {
      var existing = rows.get(function);
      expect(existing != null && existing.version() == expectedVersion && existing.pending() != null, function,
          expectedVersion);
      // Como el UPDATE: el modo y, si lo trae, el respaldo programado pasan a regir.
      var promoted = existing.inForceAt(existing.pending().effectiveAt());
      return store(organizationId, function, promoted.mode(), promoted, null, expectedVersion + 1);
    }

    private FunctionAvailabilityPolicy store(UUID org, ModelFunction function, FunctionMode mode,
        FunctionAvailabilityPolicy source, PendingModeChange pending, int version) {
      var stored = new FunctionAvailabilityPolicy(org, function, mode, source.fallbackToOrganization(),
          source.fallbackCapUsd(), source.fallbackCapPeriod(), source.aiHoldHours(), pending, version,
          source.updatedBy(), NOW);
      rows.put(function, stored);
      return stored;
    }

    private void expect(boolean ok, ModelFunction function, int version) {
      if (!ok) {
        throw new FunctionPolicyConflictException(ORG, function, version, null);
      }
    }
  }

  private static final class MemoryHistory implements FunctionPolicyHistoryPort {
    final List<FunctionPolicyHistoryEntry> entries = new ArrayList<>();

    @Override
    public void append(FunctionPolicyHistoryEntry entry) {
      entries.add(entry);
    }

    @Override
    public List<FunctionPolicyHistoryEntry> list(UUID organizationId, ModelFunction function) {
      return entries.stream().filter(e -> e.function() == function).toList();
    }
  }

  private static final class MemoryImpacts implements FunctionPolicyImpactPort {
    int courses;
    int coursesWithKey;
    int keys;

    @Override
    public int courses(UUID organizationId) {
      return courses;
    }

    @Override
    public int coursesWithActiveKey(UUID organizationId, ModelFunction function) {
      return coursesWithKey;
    }

    @Override
    public int activeKeys(UUID organizationId, ModelFunction function) {
      return keys;
    }
  }

  private static final class MemoryConfigs implements FunctionModelAssignmentPort {
    final Map<ModelFunction, FunctionModelConfiguration> map = new HashMap<>();

    @Override
    public Optional<UUID> findDeploymentId(ModelFunction function) {
      return Optional.ofNullable(map.get(function)).map(FunctionModelConfiguration::modelDeploymentId);
    }

    @Override
    public Optional<FunctionModelConfiguration> findConfiguration(ModelFunction function) {
      return Optional.ofNullable(map.get(function));
    }

    @Override
    public boolean enabled(ModelFunction function) {
      return Optional.ofNullable(map.get(function)).map(FunctionModelConfiguration::enabled).orElse(false);
    }

    @Override
    public void upsert(ModelFunction function, UUID deploymentId, CallerIdentity actor) {
      map.put(function, new FunctionModelConfiguration(deploymentId, true));
    }

    @Override
    public void upsertPreservingEnabled(ModelFunction function, UUID deploymentId, CallerIdentity actor) {
      boolean was = enabled(function);
      map.put(function, new FunctionModelConfiguration(deploymentId, was));
    }

    @Override
    public void delete(ModelFunction function) {
      map.remove(function);
    }
  }

  private static final class MemoryChains implements ModelCandidateChainPort {
    final Map<ModelFunction, RuntimeChain> map = new HashMap<>();

    @Override
    public RuntimeChain loadRuntime(ModelFunction function) {
      RuntimeChain chain = map.get(function);
      if (chain == null) {
        throw new FunctionModelNotAssignedException(function);
      }
      return chain;
    }

    @Override
    public LiveCandidateState readLive(UUID deploymentId) {
      return null;
    }
  }

  @Test
  void teacherKeyOnlyWithFallbackRejectsWhenOrganizationHasNoModel() {
    configs.map.remove(ModelFunction.EVALUATOR);
    assertThatThrownBy(() -> service.change(ORG, ModelFunction.EVALUATOR,
        change(FunctionMode.TEACHER_KEY_ONLY, null), ADMIN, null))
        .satisfies(e -> assertCode(e, CatalogCodes.LLM_FUNCTION_POLICY_FALLBACK_WITHOUT_MODEL))
        .hasMessage("La organización no tiene un modelo habilitado para esta función: "
            + "asigná uno antes de activar el respaldo.");

    configs.map.put(ModelFunction.EVALUATOR, new FunctionModelConfiguration(UUID.randomUUID(), false));
    assertThatThrownBy(() -> service.change(ORG, ModelFunction.EVALUATOR,
        change(FunctionMode.TEACHER_KEY_ONLY, null), ADMIN, null))
        .satisfies(e -> assertCode(e, CatalogCodes.LLM_FUNCTION_POLICY_FALLBACK_WITHOUT_MODEL));

    chains.map.remove(ModelFunction.TUTOR);
    assertThatThrownBy(() -> service.change(ORG, ModelFunction.TUTOR,
        change(FunctionMode.TEACHER_KEY_ONLY, null), ADMIN, null))
        .satisfies(e -> assertCode(e, CatalogCodes.LLM_FUNCTION_POLICY_FALLBACK_WITHOUT_MODEL));

    chains.map.put(ModelFunction.TUTOR,
        new ModelCandidateChainPort.RuntimeChain(ModelFunction.TUTOR, false, List.of()));
    assertThatThrownBy(() -> service.change(ORG, ModelFunction.TUTOR,
        change(FunctionMode.TEACHER_KEY_ONLY, null), ADMIN, null))
        .satisfies(e -> assertCode(e, CatalogCodes.LLM_FUNCTION_POLICY_FALLBACK_WITHOUT_MODEL));
  }

  @Test
  void teacherKeyOnlyWithFallbackAcceptsWhenOrganizationHasModel() {
    configs.map.put(ModelFunction.EVALUATOR, new FunctionModelConfiguration(UUID.randomUUID(), true));
    var view = service.change(ORG, ModelFunction.EVALUATOR,
        change(FunctionMode.TEACHER_KEY_ONLY, null), ADMIN, null);

    assertThat(view.policy().fallbackToOrganization()).isTrue();
    assertThat(view.policy().pending().mode()).isEqualTo(FunctionMode.TEACHER_KEY_ONLY);
  }

  @Test
  void teacherKeyOnlyWithoutFallbackAcceptsWhenOrganizationHasNoModel() {
    configs.map.remove(ModelFunction.EVALUATOR);
    Change noFallback = new Change(FunctionMode.TEACHER_KEY_ONLY, null, false, null, null, null, false, "motivo");
    var view = service.change(ORG, ModelFunction.EVALUATOR, noFallback, ADMIN, null);

    assertThat(view.policy().pending().fallback().toOrganization()).isFalse();
    assertThat(view.policy().pending().mode()).isEqualTo(FunctionMode.TEACHER_KEY_ONLY);
  }

  @Test
  void organizationModeWithFallbackAcceptsWhenOrganizationHasNoModel() {
    configs.map.remove(ModelFunction.EVALUATOR);
    Change orgMode = new Change(FunctionMode.ORGANIZATION, null, true, null, null, null, false, "motivo");
    var view = service.change(ORG, ModelFunction.EVALUATOR, orgMode, ADMIN, null);

    assertThat(view.policy().mode()).isEqualTo(FunctionMode.ORGANIZATION);
    assertThat(view.policy().fallbackToOrganization()).isTrue();
  }

  @Test
  void codeAgentAcceptsTeacherKeyOnlyMode() {
    var body = new Change(FunctionMode.TEACHER_KEY_ONLY, null, false, null, null, null, false, "motivo");
    var view = service.change(ORG, ModelFunction.CODE_AGENT, body, ADMIN, null);
    assertThat(view.policy().pending().mode()).isEqualTo(FunctionMode.TEACHER_KEY_ONLY);
    assertThat(service.impact(ORG, ModelFunction.CODE_AGENT, FunctionMode.TEACHER_KEY_ONLY).mode())
        .isEqualTo(FunctionMode.TEACHER_KEY_ONLY);
  }

  @Test
  void codeAgentAcceptsOrganizationAndOffModes() {
    var orgView = service.change(ORG, ModelFunction.CODE_AGENT,
        change(FunctionMode.ORGANIZATION, null), ADMIN, null);
    assertThat(orgView.policy().mode()).isEqualTo(FunctionMode.ORGANIZATION);

    var offView = service.change(ORG, ModelFunction.CODE_AGENT,
        change(FunctionMode.OFF, null), ADMIN, null);
    assertThat(offView.policy().pending().mode()).isEqualTo(FunctionMode.OFF);

    var impactOrg = service.impact(ORG, ModelFunction.CODE_AGENT, FunctionMode.ORGANIZATION);
    assertThat(impactOrg.mode()).isEqualTo(FunctionMode.ORGANIZATION);

    var impactOff = service.impact(ORG, ModelFunction.CODE_AGENT, FunctionMode.OFF);
    assertThat(impactOff.mode()).isEqualTo(FunctionMode.OFF);
  }

  @Test
  void codeAgentIsListedInManagedFunctionsAndPolicyList() {
    assertThat(FunctionPolicyAdminService.managedFunctions()).contains(ModelFunction.CODE_AGENT);
    var list = service.list(ORG);
    assertThat(list).anyMatch(view -> view.policy().function() == ModelFunction.CODE_AGENT);
  }
}

package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.DeferredRetryAttempt;
import ar.edu.utn.frc.tup.piv.llm.application.model.FunctionModelConfiguration;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiHoldPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FallbackSpendPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort.ModelCandidate;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelDeploymentPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.PersonalKeyRouting.KeyCheck;
import ar.edu.utn.frc.tup.piv.llm.application.service.PersonalKeyRouting.KeyState;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionPolicyContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionAvailabilityPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionMode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** La retención del evaluador (fase 4a): solo los cortes de la política retienen, con la causa y las horas de la
 * organización; sin fila de política, con la función sirviendo o sin modelo asignado no hay retención. */
class EvaluatorPolicyHoldTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID ORG = UUID.randomUUID();
  private static final Instant NOW = Instant.parse("2026-11-10T12:00:00Z");
  private static final int HOURS = 36;

  private final FunctionPolicyPort policies = mock(FunctionPolicyPort.class);
  private final PersonalKeyRouting routing = mock(PersonalKeyRouting.class);
  private final FunctionModelAssignmentPort configs = mock(FunctionModelAssignmentPort.class);
  private final AiHoldPort holds = mock(AiHoldPort.class);
  private final EvaluatorPolicyHold hold =
      new EvaluatorPolicyHold(configs, holds, Clock.fixed(NOW, ZoneOffset.UTC));

  EvaluatorPolicyHoldTest() {
    var organizations = mock(PersonalKeyOrganization.class);
    when(organizations.organizationOfCourse(COURSE)).thenReturn(Optional.of(ORG));
    when(policies.find(any(), any())).thenReturn(Optional.empty());
    when(routing.policies()).thenReturn(new FunctionPolicyContext(policies, organizations,
        mock(FallbackSpendPort.class), mock(ModelDeploymentPort.class), Clock.systemUTC()));
    when(routing.inspect(any(), any())).thenReturn(KeyCheck.ABSENT);
    when(configs.findConfiguration(eq(ModelFunction.EVALUATOR), any())).thenReturn(Optional.of(
        new FunctionModelConfiguration(UUID.randomUUID(), true)));
    hold.setPersonalKeys(routing);
  }

  private void policy(FunctionMode mode, boolean fallback) {
    var base = FunctionAvailabilityPolicy.defaultFor(ORG, ModelFunction.EVALUATOR);
    when(policies.find(ORG, ModelFunction.EVALUATOR)).thenReturn(Optional.of(
        new FunctionAvailabilityPolicy(ORG, ModelFunction.EVALUATOR, mode, fallback, null, null, HOURS, null, 1,
            UUID.randomUUID(), base.updatedAt())));
  }

  private void key(KeyState state) {
    var candidate = new ModelCandidate(0, new ModelDeploymentSummary(UUID.randomUUID(), "FAKE", "teacher", "v1",
        "ENABLED"), UUID.randomUUID());
    when(routing.inspect(any(), any())).thenReturn(new KeyCheck(state, candidate, null));
  }

  @Test
  void withoutAPolicyContextOrARowNothingIsHeld() {
    var bare = new EvaluatorPolicyHold(configs, holds);

    assertThat(bare.holdFor(COURSE, null)).isEmpty();
    assertThat(hold.holdFor(COURSE, null)).as("sin fila de política").isEmpty();
    assertThat(hold.holdFor(null, null)).as("sin curso").isEmpty();
    policy(FunctionMode.ORGANIZATION, true);
    key(KeyState.USABLE);
    assertThat(hold.holdFor(COURSE, null)).as("sirve").isEmpty();
  }

  @Test
  void teacherKeyOnlyWithoutKeyHoldsForThePolicyHours() {
    policy(FunctionMode.TEACHER_KEY_ONLY, false);

    assertThat(hold.holdFor(COURSE, UUID.randomUUID()))
        .contains(new EvaluatorPolicyHold.Hold("FUNCTION_REQUIRES_TEACHER_KEY", Duration.ofHours(HOURS)));
  }

  @Test
  void aSwitchedOffFunctionIsHeldEvenWithAUsableKey() {
    policy(FunctionMode.OFF, true);
    key(KeyState.USABLE);

    assertThat(hold.holdFor(COURSE, null).orElseThrow().cause()).isEqualTo("FUNCTION_OFF");
  }

  @Test
  void aKeyThatCannotServeAndHasNoFallbackIsHeldAsTeacherKeyUnavailable() {
    policy(FunctionMode.TEACHER_KEY_ONLY, false);
    for (KeyState state : new KeyState[] {KeyState.SUSPENDED, KeyState.NO_BALANCE, KeyState.STUDENT_CAP}) {
      key(state);

      assertThat(hold.holdFor(COURSE, null).orElseThrow().cause()).as(state.name())
          .isEqualTo("TEACHER_KEY_UNAVAILABLE");
    }
  }

  @Test
  void aUsableTeacherKeyServesSoNothingIsHeld() {
    policy(FunctionMode.TEACHER_KEY_ONLY, false);
    key(KeyState.USABLE);

    assertThat(hold.holdFor(COURSE, null)).isEmpty();
  }

  @Test
  void aCourseWithoutAnAssignedModelIsNotHeldByThePolicy() {
    policy(FunctionMode.ORGANIZATION, true);
    when(configs.findConfiguration(eq(ModelFunction.EVALUATOR), any())).thenReturn(Optional.empty());

    assertThat(hold.holdFor(COURSE, null)).isEmpty();
  }

  @Test
  void parkingStoresTheCauseAndTheDeadlineCountedFromNow() {
    var attempt = new DeferredRetryAttempt(UUID.randomUUID(), COURSE, UUID.randomUUID(), UUID.randomUUID(), null,
        null);

    hold.park(attempt, new EvaluatorPolicyHold.Hold("FUNCTION_OFF", Duration.ofHours(HOURS)));

    verify(holds).holdEvaluation(attempt, "FUNCTION_OFF", NOW.plus(Duration.ofHours(HOURS)));
  }
}

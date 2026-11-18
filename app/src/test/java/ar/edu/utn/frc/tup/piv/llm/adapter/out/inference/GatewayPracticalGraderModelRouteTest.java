package ar.edu.utn.frc.tup.piv.llm.adapter.out.inference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.FunctionModelConfigRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ModelDeploymentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FallbackSpendPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InferenceModelPort.Route;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort.ModelCandidate;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelDeploymentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelInvocationPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.PersonalKeyOrganization;
import ar.edu.utn.frc.tup.piv.llm.application.service.PersonalKeyRouting;
import ar.edu.utn.frc.tup.piv.llm.application.service.PersonalKeyRouting.KeyCheck;
import ar.edu.utn.frc.tup.piv.llm.application.service.PersonalKeyRouting.KeyState;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionPolicyContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation.WaitReason;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionAvailabilityPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionMode;
import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Por dónde sale el evaluador de prácticos con la política de la organización (fase 4a): la retiene si la política
 * corta la función, sale por la key del docente si es la que sirve y, sin fila de política, rige lo de siempre. */
class GatewayPracticalGraderModelRouteTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID ORG = UUID.randomUUID();
  private static final Duration HOLD = Duration.ofHours(48);

  private final FunctionPolicyPort policies = mock(FunctionPolicyPort.class);
  private final PersonalKeyRouting routing = mock(PersonalKeyRouting.class);
  private final FunctionModelConfigRepository configs = mock(FunctionModelConfigRepository.class);
  private final GatewayPracticalGraderModel model;

  GatewayPracticalGraderModelRouteTest() {
    var organizations = mock(PersonalKeyOrganization.class);
    when(organizations.organizationOfCourse(COURSE)).thenReturn(Optional.of(ORG));
    when(policies.find(any(), any())).thenReturn(Optional.empty());
    when(routing.policies()).thenReturn(new FunctionPolicyContext(policies, organizations,
        mock(FallbackSpendPort.class), mock(ModelDeploymentPort.class), Clock.systemUTC()));
    when(routing.inspect(any(), any())).thenReturn(KeyCheck.ABSENT);
    var org = new ModelDeploymentSummary(UUID.randomUUID(), "FAKE", "org-model", "v1", "ENABLED");
    enable(org, true);
    model = new GatewayPracticalGraderModel(configs, mock(ModelDeploymentRepository.class),
        mock(ModelInvocationPort.class), mock(GatewayExecutor.class), mock(GatewayUsageLog.class),
        new PracticalInferenceLimits(10, Duration.ofSeconds(5)));
    model.setPersonalKeys(routing);
  }

  private void enable(ModelDeploymentSummary org, boolean enabled) {
    when(configs.find(ModelFunction.PRACTICAL_GRADER, COURSE))
        .thenReturn(Optional.of(new FunctionModelConfigRepository.Config(org.id(), enabled)));
  }

  private void policy(FunctionMode mode, boolean fallback) {
    var base = FunctionAvailabilityPolicy.defaultFor(ORG, ModelFunction.PRACTICAL_GRADER);
    when(policies.find(ORG, ModelFunction.PRACTICAL_GRADER)).thenReturn(Optional.of(
        new FunctionAvailabilityPolicy(ORG, ModelFunction.PRACTICAL_GRADER, mode, fallback, null, null,
            (int) HOLD.toHours(), null, 1, UUID.randomUUID(), base.updatedAt())));
  }

  private void key(KeyState state) {
    var candidate = new ModelCandidate(0, new ModelDeploymentSummary(UUID.randomUUID(), "FAKE", "teacher", "v1",
        "ENABLED"), UUID.randomUUID());
    when(routing.inspect(any(), any())).thenReturn(new KeyCheck(state, candidate, null));
  }

  @Test
  void withoutKeyRoutingOrPolicyRowTheOrganizationServesAsBefore() {
    var bare = new GatewayPracticalGraderModel(configs, mock(ModelDeploymentRepository.class),
        mock(ModelInvocationPort.class), mock(GatewayExecutor.class), mock(GatewayUsageLog.class),
        new PracticalInferenceLimits(10, Duration.ofSeconds(5)));

    assertThat(bare.route(COURSE)).isEqualTo(Route.ORGANIZATION);
    assertThat(model.route(COURSE)).isEqualTo(Route.ORGANIZATION);
  }

  @Test
  void aUsableTeacherKeyRoutesPersonallyWithoutAPolicyRow() {
    key(KeyState.USABLE);

    assertThat(model.route(COURSE)).isEqualTo(Route.PERSONAL);
  }

  @Test
  void aTeacherKeyRouteNeedsNoOrganizationModelToBeAccepted() {
    when(configs.find(ModelFunction.PRACTICAL_GRADER, COURSE)).thenReturn(Optional.empty());
    key(KeyState.USABLE);

    assertThat(model.route(COURSE)).isEqualTo(Route.PERSONAL);
  }

  @Test
  void aKeyThatCannotServeWithoutAPolicyRowRoutesToTheOrganization() {
    for (KeyState state : new KeyState[] {KeyState.SUSPENDED, KeyState.NO_BALANCE}) {
      key(state);

      assertThat(model.route(COURSE)).as(state.name()).isEqualTo(Route.ORGANIZATION);
    }
  }

  @Test
  void aSavedPolicyKeepsTodaysBehaviour() {
    policy(FunctionMode.TEACHER_KEY_ONLY, false);
    key(KeyState.SUSPENDED);

    assertThat(model.route(COURSE)).isEqualTo(Route.held(WaitReason.TEACHER_KEY_UNAVAILABLE, HOLD));
  }

  @Test
  void teacherKeyOnlyWithoutKeyIsHeldWithThePolicyHours() {
    policy(FunctionMode.TEACHER_KEY_ONLY, false);

    assertThat(model.route(COURSE))
        .isEqualTo(Route.held(WaitReason.FUNCTION_REQUIRES_TEACHER_KEY, HOLD));
  }

  @Test
  void aFunctionTurnedOffIsHeldEvenWithAKey() {
    policy(FunctionMode.OFF, true);
    key(KeyState.USABLE);

    assertThat(model.route(COURSE)).isEqualTo(Route.held(WaitReason.FUNCTION_OFF, HOLD));
  }

  @Test
  void aKeyThatCannotServeAndHasNoFallbackIsHeldAsTeacherKeyUnavailable() {
    policy(FunctionMode.TEACHER_KEY_ONLY, false);
    for (KeyState state : new KeyState[] {KeyState.SUSPENDED, KeyState.NO_BALANCE, KeyState.STUDENT_CAP}) {
      key(state);

      assertThat(model.route(COURSE)).as(state.name())
          .isEqualTo(Route.held(WaitReason.TEACHER_KEY_UNAVAILABLE, HOLD));
    }
  }

  @Test
  void aUsableTeacherKeyServesWithoutTheOrganizationBudget() {
    policy(FunctionMode.TEACHER_KEY_ONLY, false);
    key(KeyState.USABLE);

    assertThat(model.route(COURSE)).isEqualTo(Route.PERSONAL);
  }

  @Test
  void anOrganizationModeWithoutKeyOrADisabledFunctionWithoutAPolicyCutKeepsTodaysPath() {
    policy(FunctionMode.ORGANIZATION, true);
    assertThat(model.route(COURSE)).isEqualTo(Route.ORGANIZATION);

    enable(new ModelDeploymentSummary(UUID.randomUUID(), "FAKE", "org-model", "v1", "ENABLED"), false);
    assertThat(model.route(COURSE)).as("enabled=false no es un corte de política").isEqualTo(Route.ORGANIZATION);
  }

  @Test
  void aCourseWithoutAnAssignedModelIsNotHeldByThePolicy() {
    policy(FunctionMode.ORGANIZATION, true);
    when(configs.find(ModelFunction.PRACTICAL_GRADER, COURSE)).thenReturn(Optional.empty());

    assertThat(model.route(COURSE)).isEqualTo(Route.ORGANIZATION);
  }
}

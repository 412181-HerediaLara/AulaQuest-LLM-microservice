package ar.edu.utn.frc.tup.piv.llm.adapter.out.openanswer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.FunctionModelConfigRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ModelDeploymentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FallbackSpendPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort.ModelCandidate;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelDeploymentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelInvocationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.OperationDeadline;
import ar.edu.utn.frc.tup.piv.llm.application.service.PersonalKeyOrganization;
import ar.edu.utn.frc.tup.piv.llm.application.service.PersonalKeyRouting;
import ar.edu.utn.frc.tup.piv.llm.application.service.PersonalKeyRouting.KeyCheck;
import ar.edu.utn.frc.tup.piv.llm.application.service.PersonalKeyRouting.KeyState;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionPolicyContext;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.AiCorrectionUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionAvailabilityPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionMode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Con {@code ai_outcome: UNAVAILABLE}, el corrector de abiertas informa el motivo del resolver cuando la política
 * de la organización cortó la IA (4.70.0): función apagada, key del docente exigida, suspendida, sin saldo o
 * en el tope del alumno. Una falla del proveedor no lleva motivo. */
class GatewayOpenAnswerJudgeUnavailableReasonTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID ORG = UUID.randomUUID();
  private static final OperationDeadline DEADLINE = () -> Duration.ofSeconds(9);

  private final FunctionPolicyPort policies = mock(FunctionPolicyPort.class);
  private final PersonalKeyRouting routing = mock(PersonalKeyRouting.class);
  private final FunctionModelConfigRepository configs = mock(FunctionModelConfigRepository.class);
  private final ModelInvocationPort adapter = mock(ModelInvocationPort.class);
  private final GatewayOpenAnswerJudge judge;

  GatewayOpenAnswerJudgeUnavailableReasonTest() {
    var organizations = mock(PersonalKeyOrganization.class);
    when(organizations.organizationOfCourse(COURSE)).thenReturn(Optional.of(ORG));
    when(policies.find(any(), any())).thenReturn(Optional.empty());
    when(routing.policies()).thenReturn(new FunctionPolicyContext(policies, organizations,
        mock(FallbackSpendPort.class), mock(ModelDeploymentPort.class), Clock.systemUTC()));
    when(routing.inspect(any(), any())).thenReturn(KeyCheck.ABSENT);
    var org = new ModelDeploymentSummary(UUID.randomUUID(), "FAKE", "org-model", "v1", "ENABLED");
    when(configs.find(ModelFunction.OPEN_ANSWER_GRADER, COURSE))
        .thenReturn(Optional.of(new FunctionModelConfigRepository.Config(org.id(), true)));
    var deployments = mock(ModelDeploymentRepository.class);
    when(deployments.byId(org.id())).thenReturn(Optional.of(org));
    judge = new GatewayOpenAnswerJudge(configs, deployments, adapter, GatewayExecutor.disabled(),
        new ObjectMapper(), Duration.ofSeconds(2));
    judge.setPersonalKeys(routing);
  }

  private void policy(FunctionMode mode) {
    var base = FunctionAvailabilityPolicy.defaultFor(ORG, ModelFunction.OPEN_ANSWER_GRADER);
    when(policies.find(ORG, ModelFunction.OPEN_ANSWER_GRADER)).thenReturn(Optional.of(
        new FunctionAvailabilityPolicy(ORG, ModelFunction.OPEN_ANSWER_GRADER, mode, false, null, null, 72, null, 1,
            UUID.randomUUID(), base.updatedAt())));
  }

  private void key(KeyState state) {
    var candidate = new ModelCandidate(0, new ModelDeploymentSummary(UUID.randomUUID(), "FAKE", "teacher", "v1",
        "ENABLED"), UUID.randomUUID());
    when(routing.inspect(any(), any())).thenReturn(new KeyCheck(state, candidate, null));
  }

  private String reasonOfEvaluate() {
    var failure = new AiCorrectionUnavailableException[1];
    assertThatThrownBy(() -> AiCallScope.with(
        new AiCallAttribution(AiCallDomain.OPEN_ANSWER_GRADER, COURSE, UUID.randomUUID()),
        () -> judge.evaluate("¿Qué es X?", null, List.of(), "es una cosa", DEADLINE)))
        .isInstanceOfSatisfying(AiCorrectionUnavailableException.class, thrown -> failure[0] = thrown);
    return failure[0].unavailableReason();
  }

  @Test
  void aFunctionSwitchedOffReportsFunctionOff() {
    policy(FunctionMode.OFF);

    assertThat(reasonOfEvaluate()).isEqualTo("FUNCTION_OFF");
  }

  @Test
  void teacherKeyOnlyWithoutKeyReportsFunctionRequiresTeacherKey() {
    policy(FunctionMode.TEACHER_KEY_ONLY);

    assertThat(reasonOfEvaluate()).isEqualTo("FUNCTION_REQUIRES_TEACHER_KEY");
  }

  @Test
  void aKeyThatCannotServeReportsItsReason() {
    policy(FunctionMode.TEACHER_KEY_ONLY);
    key(KeyState.SUSPENDED);
    assertThat(reasonOfEvaluate()).isEqualTo("KEY_SUSPENDED");
    key(KeyState.NO_BALANCE);
    assertThat(reasonOfEvaluate()).isEqualTo("KEY_NO_BALANCE");
    key(KeyState.STUDENT_CAP);
    assertThat(reasonOfEvaluate()).isEqualTo("STUDENT_CAP");
  }

  @Test
  void aProviderFailureCarriesNoReason() {
    when(adapter.invoke(any(ar.edu.utn.frc.tup.piv.llm.application.port.out.ResolvedModelInvocation.class))).thenThrow(new IllegalStateException("proveedor caído"));

    assertThat(reasonOfEvaluate()).isNull();
  }

  @Test
  void theReasonIsFoundInTheCauseChainAndOnlyForPolicyCuts() {
    assertThat(PolicyUnavailableReason.of(
        new IllegalStateException("envuelta", FunctionUnavailableException.fallbackCapReached(null))))
        .isEqualTo("FALLBACK_CAP");
    assertThat(PolicyUnavailableReason.of(FunctionUnavailableException.teacherKeyFailed()))
        .isEqualTo("KEY_SUSPENDED");
    assertThat(PolicyUnavailableReason.of(new IllegalStateException("otra"))).isNull();
    assertThat(PolicyUnavailableReason.of(null)).isNull();
  }
}

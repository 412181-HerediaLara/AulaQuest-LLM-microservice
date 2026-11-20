package ar.edu.utn.frc.tup.piv.llm.adapter.out.openanswer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.FunctionModelConfigRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ModelDeploymentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FallbackSpendPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort.ModelCandidate;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelDeploymentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelInvocationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.OperationDeadline;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ResolvedModelInvocation;
import ar.edu.utn.frc.tup.piv.llm.application.service.PersonalKeyOrganization;
import ar.edu.utn.frc.tup.piv.llm.application.service.PersonalKeyRouting;
import ar.edu.utn.frc.tup.piv.llm.application.service.PersonalKeyRouting.KeyCheck;
import ar.edu.utn.frc.tup.piv.llm.application.service.PersonalKeyRouting.KeyState;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallCostCalculator;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionPolicyContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FallbackCapPeriod;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionAvailabilityPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionMode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/** Auditoría IA 2026-11-19 (K1): cuando el corrector de abiertas sale por el respaldo de la
 * organización con tope, el ledger del respaldo suma el costo real de la respuesta y no cero;
 * con cero el tope nunca se consumía. */
class GatewayOpenAnswerJudgeFallbackCostTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID ORG = UUID.randomUUID();
  private static final OperationDeadline DEADLINE = () -> Duration.ofSeconds(9);
  private static final String VERDICT =
      "{\"correct\": true, \"score\": 0.8, \"justification\": \"Bien explicado.\"}";
  private static final BigDecimal REAL_COST = new BigDecimal("0.00420000");

  private final FunctionPolicyPort policies = mock(FunctionPolicyPort.class);
  private final PersonalKeyRouting routing = mock(PersonalKeyRouting.class);
  private final FallbackSpendPort spend = mock(FallbackSpendPort.class);
  private final ModelInvocationPort adapter = mock(ModelInvocationPort.class);
  private final GatewayOpenAnswerJudge judge;

  GatewayOpenAnswerJudgeFallbackCostTest() {
    var organizations = mock(PersonalKeyOrganization.class);
    when(organizations.organizationOfCourse(COURSE)).thenReturn(Optional.of(ORG));
    var context = new FunctionPolicyContext(policies, organizations, spend, mock(ModelDeploymentPort.class),
        Clock.systemUTC());
    var costs = mock(AiCallCostCalculator.class);
    when(costs.cost("FAKE", "org-model", 10, 5)).thenReturn(REAL_COST);
    ReflectionTestUtils.setField(context, "costs", costs);
    when(routing.policies()).thenReturn(context);
    var base = FunctionAvailabilityPolicy.defaultFor(ORG, ModelFunction.OPEN_ANSWER_GRADER);
    when(policies.find(any(), any())).thenReturn(Optional.empty());
    when(policies.find(ORG, ModelFunction.OPEN_ANSWER_GRADER)).thenReturn(Optional.of(
        new FunctionAvailabilityPolicy(ORG, ModelFunction.OPEN_ANSWER_GRADER, FunctionMode.TEACHER_KEY_ONLY, true,
            new BigDecimal("5"), FallbackCapPeriod.MONTH, 72, null, 1, UUID.randomUUID(), base.updatedAt())));
    var teacher = new ModelCandidate(0, new ModelDeploymentSummary(UUID.randomUUID(), "FAKE", "teacher", "v1",
        "ENABLED"), UUID.randomUUID());
    when(routing.inspect(any(), any())).thenReturn(new KeyCheck(KeyState.STUDENT_CAP, teacher, null));
    when(spend.available(any(), any())).thenReturn(new BigDecimal("5"));
    when(spend.reserve(any(), any(), any())).thenReturn(true);

    var org = new ModelDeploymentSummary(UUID.randomUUID(), "FAKE", "org-model", "v1", "ENABLED");
    var configs = mock(FunctionModelConfigRepository.class);
    when(configs.find(ModelFunction.OPEN_ANSWER_GRADER, COURSE))
        .thenReturn(Optional.of(new FunctionModelConfigRepository.Config(org.id(), true)));
    var deployments = mock(ModelDeploymentRepository.class);
    when(deployments.byId(org.id())).thenReturn(Optional.of(org));
    when(adapter.invoke(any(ResolvedModelInvocation.class)))
        .thenReturn(new ModelInvocationResult(VERDICT, "FAKE", "org-model", 10, 5));
    judge = new GatewayOpenAnswerJudge(configs, deployments, adapter, GatewayExecutor.disabled(),
        new ObjectMapper(), Duration.ofSeconds(2));
    judge.setPersonalKeys(routing);
  }

  @Test
  void theFallbackLedgerIsSettledWithTheRealCostOfTheReply() {
    var evaluation = AiCallScope.with(
        new AiCallAttribution(AiCallDomain.OPEN_ANSWER_GRADER, COURSE, UUID.randomUUID()),
        () -> judge.evaluate("¿Qué es X?", null, List.of(), "es una cosa", DEADLINE));

    assertThat(evaluation.model()).isEqualTo("org-model");
    verify(spend).settle(any(), any(), eq(REAL_COST));
  }
}

package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.FunctionModelConfiguration;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FallbackSpendPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort.ModelCandidate;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort.RuntimeChain;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelDeploymentPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionAvailabilityResolver;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionAvailabilityResolver.Decision;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionAvailabilityResolver.Reason;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionAvailabilityResolver.Source;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionAvailabilityResolver.Status;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionPolicyContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyUse;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionAvailabilityPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionMode;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Desde V276 el @agente es una función más: su política y su modelo no dependen de los del Tutor. Apagar
 * uno deja al otro como estaba y cambiar el modo del Tutor no cambia el del Agente. Lo único compartido es la
 * dependencia del clasificador (MODERATOR), que bloquea a los dos. */
class AgentIndependentFromTutorTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID ORG = UUID.randomUUID();
  private static final UUID STUDENT = UUID.randomUUID();
  private static final UUID ADMIN = UUID.randomUUID();
  private static final Instant NOW = Instant.parse("2026-11-17T12:00:00Z");
  private static final UUID TUTOR_MODEL = UUID.randomUUID();
  private static final UUID AGENT_MODEL = UUID.randomUUID();
  private static final Optional<FunctionModelConfiguration> OWN_MODEL =
      Optional.of(new FunctionModelConfiguration(AGENT_MODEL, true));

  private final FunctionPolicyPort policies = mock(FunctionPolicyPort.class);
  private final FunctionAvailabilityResolver resolver;

  AgentIndependentFromTutorTest() {
    when(policies.find(any(), any())).thenReturn(Optional.empty());
    var organizations = mock(PersonalKeyOrganization.class);
    when(organizations.organizationOfCourse(COURSE)).thenReturn(Optional.of(ORG));
    resolver = new FunctionAvailabilityResolver(null, new FunctionPolicyContext(policies, organizations,
        mock(FallbackSpendPort.class), mock(ModelDeploymentPort.class), Clock.fixed(NOW, ZoneOffset.UTC)));
  }

  @Test
  void anAgentWithoutModelIsOffAndTheTutorKeepsServing() {
    var agent = agent(Optional.empty());

    assertThat(agent.status()).as("sin modelo propio el agente no usa el del tutor").isEqualTo(Status.UNAVAILABLE);
    assertThat(agent.primary()).isEqualTo(Source.NONE);
    assertThat(agent.organizationConfig()).isEmpty();
    assertServedByTheOrganization(tutor());
  }

  @Test
  void anAgentWithADisabledRowIsOffAndTheTutorKeepsServing() {
    var agent = agent(Optional.of(new FunctionModelConfiguration(AGENT_MODEL, false)));

    assertThat(agent.status()).isEqualTo(Status.UNAVAILABLE);
    assertThat(agent.primary()).isEqualTo(Source.NONE);
    assertServedByTheOrganization(tutor());
  }

  @Test
  void turningTheAgentOffLeavesTheTutorAsItWas() {
    mode(ModelFunction.AGENT, FunctionMode.OFF);

    var agent = agent(OWN_MODEL);

    assertThat(agent.status()).isEqualTo(Status.UNAVAILABLE);
    assertThat(agent.reason()).isEqualTo(Reason.FUNCTION_OFF);
    assertThat(agent.effectiveMode()).isEqualTo(FunctionMode.OFF);
    assertServedByTheOrganization(tutor());
    assertThat(tutor().effectiveMode()).isEqualTo(FunctionMode.ORGANIZATION);
  }

  @Test
  void turningTheTutorOffLeavesTheAgentAsItWas() {
    mode(ModelFunction.TUTOR, FunctionMode.OFF);

    var tutor = tutor();

    assertThat(tutor.status()).isEqualTo(Status.UNAVAILABLE);
    assertThat(tutor.reason()).isEqualTo(Reason.FUNCTION_OFF);
    var agent = agent(OWN_MODEL);
    assertServedByTheOrganization(agent);
    assertThat(agent.effectiveMode()).as("antes heredaba OFF del tutor").isEqualTo(FunctionMode.ORGANIZATION);
    assertThat(agent.organizationConfig().orElseThrow().modelDeploymentId()).isEqualTo(AGENT_MODEL);
  }

  @Test
  void changingTheModeOfTheTutorNoLongerChangesTheModeOfTheAgent() {
    mode(ModelFunction.TUTOR, FunctionMode.TEACHER_KEY_ONLY);

    assertThat(tutor().reason()).isEqualTo(Reason.REQUIRES_TEACHER_KEY);
    assertThat(agent(OWN_MODEL).effectiveMode()).isEqualTo(FunctionMode.ORGANIZATION);
    assertServedByTheOrganization(agent(OWN_MODEL));

    mode(ModelFunction.TUTOR, FunctionMode.ORGANIZATION);
    mode(ModelFunction.AGENT, FunctionMode.TEACHER_KEY_ONLY);

    assertServedByTheOrganization(tutor());
    assertThat(agent(OWN_MODEL).effectiveMode()).as("el agente tiene modo propio")
        .isEqualTo(FunctionMode.TEACHER_KEY_ONLY);
    assertThat(agent(OWN_MODEL).reason()).isEqualTo(Reason.REQUIRES_TEACHER_KEY);
  }

  @Test
  void bothStillDependOnTheModerator() {
    mode(ModelFunction.MODERATOR, FunctionMode.OFF);

    for (Decision decision : List.of(tutor(), agent(OWN_MODEL))) {
      assertThat(decision.status()).isEqualTo(Status.UNAVAILABLE);
      assertThat(decision.reason()).isEqualTo(Reason.DEPENDENCY);
      assertThat(decision.dependency()).isEqualTo(ModelFunction.MODERATOR);
    }
  }

  private static void assertServedByTheOrganization(Decision decision) {
    assertThat(decision.status()).isEqualTo(Status.AVAILABLE);
    assertThat(decision.primary()).isEqualTo(Source.ORGANIZATION);
  }

  private void mode(ModelFunction function, FunctionMode mode) {
    when(policies.find(ORG, function)).thenReturn(Optional.of(
        new FunctionAvailabilityPolicy(ORG, function, mode, false, null, null, 72, null, 1, ADMIN, NOW)));
  }

  private Decision tutor() {
    var chain = new RuntimeChain(ModelFunction.TUTOR, true, List.of(new ModelCandidate(0,
        new ModelDeploymentSummary(TUTOR_MODEL, "fake", "tutor-model", "1", "ENABLED"), UUID.randomUUID())));
    return AiCallScope.with(new AiCallAttribution(AiCallDomain.TUTOR, COURSE, STUDENT),
        () -> resolver.decide(FunctionAvailabilityResolver.tutorQuery(() -> chain)));
  }

  private Decision agent(Optional<FunctionModelConfiguration> configuration) {
    return AiCallScope.with(new AiCallAttribution(AiCallDomain.AGENT, COURSE, STUDENT),
        () -> resolver.decide(FunctionAvailabilityResolver.query(ModelFunction.AGENT, PersonalKeyUse.AGENT,
            () -> configuration)));
  }
}

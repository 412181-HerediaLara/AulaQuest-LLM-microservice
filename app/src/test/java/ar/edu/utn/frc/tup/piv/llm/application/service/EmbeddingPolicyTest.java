package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ModelDeploymentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.model.FunctionModelConfiguration;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FallbackSpendPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionPolicyContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingConfigurationException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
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
import org.mockito.Answers;

/** EMBEDDING con política: apagado (OFF) o sin key docente posible (TEACHER_KEY_ONLY) no sirve y el RAG sigue
 * en búsqueda léxica; con ORGANIZATION o sin fila sirve como siempre. */
class EmbeddingPolicyTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID ORG = UUID.randomUUID();
  private static final Instant NOW = Instant.parse("2026-11-10T12:00:00Z");

  private EmbeddingInvocationService service(FunctionMode mode) {
    var deployments = mock(ModelDeploymentRepository.class);
    var org = new ModelDeploymentSummary(UUID.randomUUID(), "fake", "fake-embedding-768", "1", "ENABLED");
    when(deployments.byId(org.id())).thenReturn(Optional.of(org));
    var configs = mock(FunctionModelAssignmentPort.class);
    var config = new FunctionModelConfiguration(org.id(), true);
    when(configs.findConfiguration(ModelFunction.EMBEDDING)).thenReturn(Optional.of(config));
    when(configs.findConfiguration(ModelFunction.EMBEDDING, COURSE)).thenReturn(Optional.of(config));
    var adapter = mock(EmbeddingPort.class, Answers.CALLS_REAL_METHODS);
    when(adapter.embed(any())).thenReturn(new EmbeddingResult(new float[768], "fake", "fake-embedding-768"));
    var service = new EmbeddingInvocationService(configs, deployments, adapter);
    var policies = mock(FunctionPolicyPort.class);
    if (mode != null) {
      when(policies.find(ORG, ModelFunction.EMBEDDING)).thenReturn(Optional.of(new FunctionAvailabilityPolicy(ORG,
          ModelFunction.EMBEDDING, mode, true, null, null, 72, null, 1, UUID.randomUUID(), NOW)));
    }
    var organizations = mock(PersonalKeyOrganization.class);
    when(organizations.organizationOfCourse(COURSE)).thenReturn(Optional.of(ORG));
    service.setPolicies(new FunctionPolicyContext(policies, organizations, mock(FallbackSpendPort.class),
        deployments, Clock.fixed(NOW, ZoneOffset.UTC)));
    return service;
  }

  private void embed(EmbeddingInvocationService service) {
    AiCallScope.with(new AiCallAttribution(AiCallDomain.RAG, COURSE, UUID.randomUUID()),
        () -> service.embed("hola", Duration.ofSeconds(1)));
  }

  @Test
  void offAndTeacherKeyOnlyDegradeTheEmbeddingSoTheRagFallsBackToLexicalSearch() {
    assertThatThrownBy(() -> embed(service(FunctionMode.OFF))).isInstanceOf(EmbeddingConfigurationException.class);
    assertThatThrownBy(() -> embed(service(FunctionMode.TEACHER_KEY_ONLY)))
        .isInstanceOf(EmbeddingConfigurationException.class);
  }

  @Test
  void organizationModeAndNoRowServeTheEmbeddingAsAlways() {
    assertThatCode(() -> embed(service(FunctionMode.ORGANIZATION))).doesNotThrowAnyException();
    assertThatCode(() -> embed(service(null))).doesNotThrowAnyException();
  }
}

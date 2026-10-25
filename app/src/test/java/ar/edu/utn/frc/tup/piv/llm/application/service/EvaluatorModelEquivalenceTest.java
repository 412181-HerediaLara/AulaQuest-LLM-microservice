package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.FunctionModelConfiguration;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelDeploymentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** D2: "mismo modelo" = misma key (protocolo), mismo host, mismo modelo y misma versión. */
class EvaluatorModelEquivalenceTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID ACTIVE = UUID.randomUUID();
  private static final UUID CANDIDATE = UUID.randomUUID();

  private final FunctionModelAssignmentPort configs = mock(FunctionModelAssignmentPort.class);
  private final ModelDeploymentPort deployments = mock(ModelDeploymentPort.class);
  private final CourseModelAssignmentPort models = mock(CourseModelAssignmentPort.class);
  private final ProviderCredentialPort credentials = mock(ProviderCredentialPort.class);
  private final EvaluatorModelEquivalence equivalence =
      new EvaluatorModelEquivalence(configs, deployments, models, credentials);

  private void active(String provider, String host, String model, String version) {
    when(configs.findConfiguration(ModelFunction.EVALUATOR)).thenReturn(Optional.of(new FunctionModelConfiguration(ACTIVE, true)));
    register(ACTIVE, provider, host, model, version);
  }

  private void candidate(String provider, String host, String model, String version) {
    register(CANDIDATE, provider, host, model, version);
  }

  private void register(UUID deployment, String provider, String host, String model, String version) {
    UUID credential = UUID.randomUUID();
    when(deployments.byId(deployment)).thenReturn(Optional.of(new ModelDeploymentSummary(deployment, provider, model,
        version, "ENABLED")));
    when(models.candidates(List.of(deployment))).thenReturn(List.of(
        new CourseModelAssignmentPort.Candidate(deployment, true, credential, null, "chat", provider)));
    when(credentials.get(credential)).thenReturn(Optional.of(new ProviderCredentialPort.Credential(
        new ProviderCredentialPort.CredentialIdentity(credential, provider, "k"),
        new ProviderCredentialPort.CredentialSecrets(null, null, "mask", "path", 1),
        new ProviderCredentialPort.CredentialStatus(host == null ? Map.of() : Map.of("baseUrl", host), "ACTIVE",
            Instant.EPOCH))));
  }

  @Test
  void theSameProtocolHostModelAndVersionIsTheSameModel() {
    active("openai-compatible", "https://api.groq.com/openai/v1", "qwen/qwen3.8-27b", "v1");
    candidate("openai-compatible", "https://API.groq.com/other/path", "qwen/qwen3.8-27b", "v1");

    assertThat(equivalence.sameAsActive(COURSE, CANDIDATE)).isTrue();
    assertThat(equivalence.activeModelId(COURSE)).contains("qwen/qwen3.8-27b");
  }

  @Test
  void anyDifferenceInProtocolHostModelOrVersionIsAnotherModel() {
    active("openai-compatible", "https://api.groq.com", "qwen/qwen3.8-27b", "v1");

    candidate("anthropic", "https://api.groq.com", "qwen/qwen3.8-27b", "v1");
    assertThat(equivalence.sameAsActive(COURSE, CANDIDATE)).as("protocol").isFalse();
    candidate("openai-compatible", "https://openrouter.ai", "qwen/qwen3.8-27b", "v1");
    assertThat(equivalence.sameAsActive(COURSE, CANDIDATE)).as("host").isFalse();
    candidate("openai-compatible", "https://api.groq.com", "qwen/qwen3.8-72b", "v1");
    assertThat(equivalence.sameAsActive(COURSE, CANDIDATE)).as("model").isFalse();
    candidate("openai-compatible", "https://api.groq.com", "qwen/qwen3.8-27b", "v2");
    assertThat(equivalence.sameAsActive(COURSE, CANDIDATE)).as("version").isFalse();
    candidate("openai-compatible", null, "qwen/qwen3.8-27b", "v1");
    assertThat(equivalence.sameAsActive(COURSE, CANDIDATE)).as("missing host").isFalse();
  }

  @Test
  void aCourseEvaluatorWinsOverTheGlobalOneAndWithoutAnEnabledEvaluatorNothingMatches() {
    UUID courseModel = UUID.randomUUID();
    active("openai-compatible", "https://api.groq.com", "global-model", "v1");
    when(configs.findConfiguration(ModelFunction.EVALUATOR, COURSE))
        .thenReturn(Optional.of(new FunctionModelConfiguration(courseModel, true)));
    register(courseModel, "openai-compatible", "https://api.groq.com", "course-model", "v1");
    candidate("openai-compatible", "https://api.groq.com", "course-model", "v1");

    assertThat(equivalence.sameAsActive(COURSE, CANDIDATE)).isTrue();

    when(configs.findConfiguration(ModelFunction.EVALUATOR, COURSE))
        .thenReturn(Optional.of(new FunctionModelConfiguration(courseModel, false)));
    assertThat(equivalence.sameAsActive(COURSE, CANDIDATE)).isFalse();
    assertThat(equivalence.activeModelId(COURSE)).isEmpty();
    assertThat(equivalence.sameAsActive(UUID.randomUUID(), CANDIDATE)).isFalse();
  }

  @Test
  void twoKeysWithoutAHostOrVersionAreComparedAsEmpty() {
    active("openai-compatible", null, "m", null);
    candidate("openai-compatible", null, "m", null);

    assertThat(equivalence.sameAsActive(COURSE, CANDIDATE)).isTrue();
  }

  @Test
  void aModelWhoseKeyOrDeploymentIsGoneNeverMatches() {
    active("openai-compatible", "https://api.groq.com", "m", "v1");
    when(deployments.byId(CANDIDATE)).thenReturn(Optional.empty());
    assertThat(equivalence.sameAsActive(COURSE, CANDIDATE)).isFalse();

    when(deployments.byId(CANDIDATE)).thenReturn(Optional.of(new ModelDeploymentSummary(CANDIDATE, "openai-compatible",
        "m", "v1", "ENABLED")));
    when(models.candidates(List.of(CANDIDATE))).thenReturn(List.of());
    assertThat(equivalence.sameAsActive(COURSE, CANDIDATE)).isFalse();

    UUID credential = UUID.randomUUID();
    when(models.candidates(List.of(CANDIDATE))).thenReturn(List.of(
        new CourseModelAssignmentPort.Candidate(CANDIDATE, true, credential, null, "chat", "openai-compatible")));
    when(credentials.get(credential)).thenReturn(Optional.empty());
    assertThat(equivalence.sameAsActive(COURSE, CANDIDATE)).isFalse();
  }
}

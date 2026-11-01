package ar.edu.utn.frc.tup.piv.llm.provider.fake;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.InferenceSettings;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** El asistente fake responde la forma que espera el servicio. */
class FakeEvaluatorAuthoringReplyFactoryTest {
  private final ObjectMapper mapper = new ObjectMapper();
  private final FakeProviderAdapter adapter = new FakeProviderAdapter(new ObjectMapper());
  private final ProviderCredentialMaterial credential = new ProviderCredentialMaterial("fake", Map.of(), Map.of());

  private JsonNode invoke(String prompt) throws Exception {
    var invocation = new ProviderInvocation(FakeProviderAdapter.EVALUATOR_AUTHORING_MODEL_ID, prompt,
        new InferenceSettings("test", null, null, null, null, false, 512), Duration.ofSeconds(1));
    return mapper.readTree(adapter.invoke(credential, invocation).text());
  }

  @Test
  void aPromptDraftComesWithADetailedPromptAndAWarning() throws Exception {
    JsonNode reply = invoke(FakeEvaluatorAuthoringReplyFactory.PROMPT_DRAFT_TASK + "\n<prompt_docente>x</prompt_docente>");

    assertThat(reply.path("detailed_prompt").asText()).isNotBlank();
    assertThat(reply.path("warnings").get(0).path("type").asText()).isEqualTo("ASSUMPTION");
  }

  @Test
  void aGoldenCaseScoresEveryRequestedKeyByLevel() throws Exception {
    JsonNode reply = invoke(FakeEvaluatorAuthoringReplyFactory.GOLDEN_CASE_TASK + "\nCLAVES: clarity,autonomy\nNIVEL: HIGH\n");

    assertThat(reply.path("transcript")).hasSize(2);
    assertThat(reply.path("reference_scores").path("clarity").asInt()).isEqualTo(90);
    assertThat(reply.path("reference_scores").path("autonomy").asInt()).isEqualTo(90);
    assertThat(reply.path("score_justifications").path("clarity").asText()).contains("HIGH");
  }

  @Test
  void aGoldenCaseWithoutLevelOrKeysFallsBackToMediumAndNoScores() throws Exception {
    JsonNode reply = invoke(FakeEvaluatorAuthoringReplyFactory.GOLDEN_CASE_TASK);

    assertThat(reply.path("reference_scores").isEmpty()).isTrue();
  }

  @Test
  void theTaskIsRecognizedWhateverTheTemplateVersion() throws Exception {
    assertThat(invoke("TAREA: PROMPT_DETALLADO_EVALUADOR_V1\n").path("detailed_prompt").asText()).isNotBlank();
    assertThat(invoke("TAREA: PROMPT_DETALLADO_EVALUADOR_V3\n").path("detailed_prompt").asText()).isNotBlank();
    assertThat(invoke("TAREA: CASO_GOLDEN_SET_V3\nCLAVES: clarity\nNIVEL: LOW\n")
        .path("reference_scores").path("clarity").asInt()).isEqualTo(20);
  }

  @Test
  void anUnknownTaskFailsExplicitly() {
    assertThatThrownBy(() -> invoke("otra cosa"))
        .isInstanceOf(ProviderException.class).hasMessageContaining("no reconoce");
  }

  @Test
  void theAuthoringModelIsDiscoverable() {
    assertThat(adapter.discoverModels(credential)).extracting(m -> m.modelId())
        .contains(FakeProviderAdapter.EVALUATOR_AUTHORING_MODEL_ID);
  }

  @Test
  void theRubricPreflightIsSufficientUnlessThePromptAsksOtherwise() throws Exception {
    String base = FakeEvaluatorAuthoringReplyFactory.RUBRIC_PREFLIGHT_TASK + "\nCLAVES: clarity,autonomy\n";

    assertThat(invoke(base).path("sufficient").asBoolean()).isTrue();
    JsonNode insufficient = invoke(base + FakeEvaluatorAuthoringReplyFactory.INSUFFICIENT_MARKER);
    assertThat(insufficient.path("sufficient").asBoolean()).isFalse();
    assertThat(insufficient.path("missing").get(0).path("dimension_key").asText()).isEqualTo("clarity");
  }

  @Test
  void theRubricLevelsAndCasesCoverEveryKey() throws Exception {
    JsonNode levels = invoke(FakeEvaluatorAuthoringReplyFactory.RUBRIC_LEVELS_TASK + "\nCLAVES: clarity,autonomy\n");
    assertThat(levels.path("dimensions")).hasSize(2);
    assertThat(levels.at("/dimensions/1/levels/high/reference_score").asInt()).isEqualTo(90);
    assertThat(levels.at("/dimensions/0/levels/low/example").asText()).isNotBlank();

    JsonNode rubricCase = invoke(FakeEvaluatorAuthoringReplyFactory.RUBRIC_CASE_TASK + "\nCLAVES: clarity\nNIVEL: LOW\n");
    assertThat(rubricCase.path("reference_scores").path("clarity").asInt()).isEqualTo(20);
  }
}

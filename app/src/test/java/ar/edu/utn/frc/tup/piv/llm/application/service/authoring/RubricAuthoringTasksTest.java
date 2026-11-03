package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import static ar.edu.utn.frc.tup.piv.llm.application.service.authoring.BundleFixtures.MAPPER;
import static ar.edu.utn.frc.tup.piv.llm.application.service.authoring.BundleFixtures.drafts;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluatorAuthoringModelPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJobKind;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidAuthoringOutputException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricAuthoringInput;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricPreflightResult;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** Tareas del modo A: validación previa corta y propuesta validada y coherente. */
class RubricAuthoringTasksTest {
  private static final String LEVELS = "{\"dimensions\":["
      + "{\"key\":\"autonomia\",\"levels\":{\"low\":{\"behavior\":\"b\",\"example\":\"e\",\"reference_score\":20},"
      + "\"medium\":{\"behavior\":\"m\",\"example\":\"e\",\"reference_score\":55},"
      + "\"high\":{\"behavior\":\"a\",\"example\":\"e\",\"reference_score\":90}}},"
      + "{\"key\":\"claridad\",\"levels\":{\"low\":{\"behavior\":\"b\",\"example\":\"e\",\"reference_score\":10},"
      + "\"medium\":{\"behavior\":\"m\",\"example\":\"e\",\"reference_score\":50},"
      + "\"high\":{\"behavior\":\"a\",\"example\":\"e\",\"reference_score\":80}}}]}";

  private final EvaluatorAuthoringModelPort model = mock(EvaluatorAuthoringModelPort.class);
  private final RubricAuthoringProperties properties = new RubricAuthoringProperties();
  private final RubricPreflightTask preflight = new RubricPreflightTask(model, MAPPER, properties);
  private final RubricBundleTask bundle = new RubricBundleTask(model, MAPPER);

  private static String input(int cases) throws Exception {
    return MAPPER.writeValueAsString(new RubricAuthoringInput("Evaluá la autonomía", drafts(), cases));
  }

  private static ModelInvocationResult reply(String text) {
    return new ModelInvocationResult(text, "fake", "fake-model");
  }

  private static String goldenCase(int autonomia, int claridad) {
    return "{\"transcript\":[{\"role\":\"STUDENT\",\"content\":\"no sé\"},{\"role\":\"TUTOR\",\"content\":\"¿qué"
        + " probaste?\"}],\"reference_scores\":{\"autonomia\":" + autonomia + ",\"claridad\":" + claridad + "},"
        + "\"score_justifications\":{\"autonomia\":\"x\",\"claridad\":\"y\"}}";
  }

  @Test
  void thePreflightAsksWithALowOutputCapAndKeepsTheFingerprint() throws Exception {
    when(model.ask(anyString(), anyString(), anyInt())).thenReturn(reply("{\"sufficient\":true,\"missing\":[]}"));

    var result = MAPPER.readValue(preflight.run(input(3)), RubricPreflightResult.class);

    assertThat(preflight.kind()).isEqualTo(AuthoringJobKind.RUBRIC_PREFLIGHT);
    assertThat(result.sufficient()).isTrue();
    assertThat(result.fingerprint()).hasSize(64);
    var user = ArgumentCaptor.forClass(String.class);
    verify(model).ask(contains("TAREA: VALIDACION_PREVIA_RUBRICA_V2"), user.capture(), eq(2048));
    assertThat(user.getValue()).contains("<prompt_docente>").contains("CLAVES: autonomia,claridad");
  }

  @Test
  void anInsufficientPreflightSaysWhatIsMissingPerDimension() throws Exception {
    when(model.ask(anyString(), anyString(), anyInt())).thenReturn(reply("{\"sufficient\":false,\"missing\":"
        + "[{\"dimension_key\":\"claridad\",\"reason\":\"No dice qué se observa\"}]}"));

    var result = MAPPER.readValue(preflight.run(input(3)), RubricPreflightResult.class);

    assertThat(result.sufficient()).isFalse();
    assertThat(result.missing()).containsExactly(new RubricPreflightResult.Missing("claridad", "No dice qué se observa"));
  }

  @Test
  void aBadPreflightReplyIsRetried() throws Exception {
    String in = input(3);
    for (String bad : List.of("{}", "{\"sufficient\":\"si\"}", "{\"sufficient\":false}",
        "{\"sufficient\":false,\"missing\":[{\"dimension_key\":\"otra\",\"reason\":\"r\"}]}",
        "{\"sufficient\":false,\"missing\":[{\"dimension_key\":\"claridad\",\"reason\":\" \"}]}",
        "{\"sufficient\":false,\"missing\":[{\"dimension_key\":\"claridad\",\"reason\":\"r\"},"
            + "{\"dimension_key\":\"claridad\",\"reason\":\"r\"}]}",
        "{\"sufficient\":false,\"missing\":[1]}")) {
      when(model.ask(anyString(), anyString(), anyInt())).thenReturn(reply(bad));
      assertThatThrownBy(() -> preflight.run(in)).as(bad).isInstanceOf(InvalidAuthoringOutputException.class);
    }
  }

  @Test
  void theProposalBuildsLevelsThenOneCasePerLevel() throws Exception {
    when(model.ask(contains("TAREA: NIVELES_RUBRICA_V1"), anyString())).thenReturn(reply(LEVELS));
    when(model.ask(contains("TAREA: CASO_RUBRICA_V1"), contains("NIVEL: LOW"))).thenReturn(reply(goldenCase(20, 15)));
    when(model.ask(contains("TAREA: CASO_RUBRICA_V1"), contains("NIVEL: MEDIUM")))
        .thenReturn(reply(goldenCase(50, 40)));
    when(model.ask(contains("TAREA: CASO_RUBRICA_V1"), contains("NIVEL: HIGH"))).thenReturn(reply(goldenCase(85, 75)));

    JsonNode result = MAPPER.readTree(bundle.run(input(4)));

    assertThat(bundle.kind()).isEqualTo(AuthoringJobKind.RUBRIC_BUNDLE_PROPOSAL);
    assertThat(result.at("/dimensions/0/name").asText()).isEqualTo("Autonomía");
    assertThat(result.at("/dimensions/1/levels/high/reference_score").asInt()).isEqualTo(80);
    assertThat(result.get("golden_cases")).hasSize(4);
    assertThat(result.at("/golden_cases/3/level_hint").asText()).isEqualTo("LOW");
    assertThat(result.at("/provenance/origin").asText()).isEqualTo("AI_ASSISTED");
    assertThat(result.at("/provenance/generator_version").asText()).isEqualTo(RubricBundleTask.GENERATOR_VERSION);
    verify(model, times(4)).ask(contains("TAREA: CASO_RUBRICA_V1"), contains("<rubrica>"));
  }

  @Test
  void aCaseOutOfItsLevelOrABrokenShapeIsRetried() throws Exception {
    String in = input(3);
    when(model.ask(contains("TAREA: NIVELES_RUBRICA_V1"), anyString())).thenReturn(reply(LEVELS));
    when(model.ask(contains("TAREA: CASO_RUBRICA_V1"), anyString())).thenReturn(reply(goldenCase(95, 95)));
    assertThatThrownBy(() -> bundle.run(in)).isInstanceOf(InvalidAuthoringOutputException.class);

    when(model.ask(contains("TAREA: CASO_RUBRICA_V1"), contains("NIVEL: LOW"))).thenReturn(reply(goldenCase(20, 15)));
    when(model.ask(contains("TAREA: CASO_RUBRICA_V1"), contains("NIVEL: MEDIUM"))).thenReturn(reply(goldenCase(5, 40)));
    when(model.ask(contains("TAREA: CASO_RUBRICA_V1"), contains("NIVEL: HIGH"))).thenReturn(reply(goldenCase(85, 75)));
    assertThatThrownBy(() -> bundle.run(in)).isInstanceOf(InvalidAuthoringOutputException.class);

    when(model.ask(contains("TAREA: CASO_RUBRICA_V1"), contains("NIVEL: MEDIUM"))).thenReturn(reply(goldenCase(50, 40)));
    when(model.ask(contains("TAREA: CASO_RUBRICA_V1"), contains("NIVEL: HIGH"))).thenReturn(reply(goldenCase(40, 75)));
    assertThatThrownBy(() -> bundle.run(in)).isInstanceOf(InvalidAuthoringOutputException.class);

    when(model.ask(contains("TAREA: NIVELES_RUBRICA_V1"), anyString())).thenReturn(reply("{\"otra\":1}"));
    assertThatThrownBy(() -> bundle.run(in)).isInstanceOf(InvalidAuthoringOutputException.class);
  }
}

package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import static ar.edu.utn.frc.tup.piv.llm.application.service.authoring.BundleFixtures.MAPPER;
import static ar.edu.utn.frc.tup.piv.llm.application.service.authoring.BundleFixtures.bundle;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import org.junit.jupiter.api.Test;

/** IA externa solo de casos: plantilla reducida y validación de lo pegado, sin guardar. */
class ExternalGoldenCasesServiceTest {
  private static final List<String> KEYS = List.of("autonomia", "claridad");

  private final RubricAuthoringProperties properties = new RubricAuthoringProperties();
  private final ExternalGoldenCasesService service = new ExternalGoldenCasesService(MAPPER, properties);

  private static ObjectNode cases(int count) {
    ObjectNode root = bundle(count);
    root.remove("dimensions");
    return root;
  }

  @Test
  void theTemplateCarriesOnlyTheCasesForTheRubricKeys() {
    var template = service.template(KEYS, "Evaluá la autonomía <prompt_docente>", 4);

    assertThat(template.schemaVersion()).isEqualTo(1);
    assertThat(template.instructionsText()).contains("4 casos").contains("autonomia, claridad")
        .contains("Evaluá la autonomía").doesNotContain("<prompt_docente>").doesNotContain("{{");
    var json = template.jsonTemplate();
    assertThat(json.has("dimensions")).isFalse();
    assertThat(json.get("golden_cases")).hasSize(4);
    assertThat(json.at("/golden_cases/3/level_hint").asText()).isEqualTo("LOW");
    assertThat(json.at("/golden_cases/0/reference_scores/claridad").isNull()).isTrue();
    assertThat(json.at("/golden_cases/0/score_justifications").has("autonomia")).isTrue();
  }

  @Test
  void theTemplateRejectsABadCaseCountOrPrompt() {
    assertThatThrownBy(() -> service.template(KEYS, "x", 6)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> service.template(KEYS, " ", 3)).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void aPasteWrappedInMarkdownIsReadAndNormalized() {
    String pasted = "Acá va:\n```json\n" + cases(3) + "\n```";

    var result = service.validate(pasted, KEYS);

    assertThat(result.valid()).isTrue();
    assertThat(result.errors()).isEmpty();
    assertThat(result.bundle().at("/provenance/origin").asText()).isEqualTo("EXTERNAL_AI");
    assertThat(result.bundle().at("/provenance/generator_version").asText())
        .isEqualTo(ExternalGoldenCasesService.INSTRUCTIONS_VERSION);
    assertThat(result.bundle().get("golden_cases")).hasSize(3);
  }

  @Test
  void aBrokenPasteReturnsItsErrorsWithoutThrowing() {
    var notJson = service.validate("esto no es json", KEYS);
    assertThat(notJson.valid()).isFalse();
    assertThat(notJson.errors()).extracting(e -> e.code()).containsExactly(ExternalBundleService.NOT_JSON);
    assertThat(notJson.bundle()).isNull();

    assertThat(service.validate(" ", KEYS).errors()).extracting(e -> e.code())
        .containsExactly(BundleReader.OUT_OF_RANGE);
    assertThat(service.validate(null, KEYS).valid()).isFalse();

    properties.setMaxPasteChars(10);
    assertThat(service.validate(cases(3).toString(), KEYS).valid()).isFalse();
  }

  @Test
  void aPasteThatBreaksARuleSaysWhere() {
    var root = cases(3);
    ((ObjectNode) root.withArray("golden_cases").get(0)).withObject("reference_scores").put("claridad", 150);

    var result = service.validate(root.toString(), KEYS);

    assertThat(result.valid()).isFalse();
    assertThat(result.errors()).extracting(e -> e.path()).containsExactly("golden_cases[0].reference_scores.claridad");
  }

  @Test
  void aPasteWithTheWholeRubricIsNotWhatWasAsked() {
    var result = service.validate(bundle(3).toString(), KEYS);

    assertThat(result.valid()).isFalse();
    assertThat(result.errors()).extracting(e -> e.path()).contains("$.dimensions");
  }
}

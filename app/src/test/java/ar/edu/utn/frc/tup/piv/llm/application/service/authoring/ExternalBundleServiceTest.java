package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import static ar.edu.utn.frc.tup.piv.llm.application.service.authoring.BundleFixtures.MAPPER;
import static ar.edu.utn.frc.tup.piv.llm.application.service.authoring.BundleFixtures.bundle;
import static ar.edu.utn.frc.tup.piv.llm.application.service.authoring.BundleFixtures.drafts;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

/** Modo C: plantilla reducida para copiar y validación de lo pegado, sin guardar. */
class ExternalBundleServiceTest {
  private final RubricAuthoringProperties properties = new RubricAuthoringProperties();
  private final ExternalBundleService service = new ExternalBundleService(MAPPER, properties);

  @Test
  void theTemplateCarriesOnlyWhatThePersonCompletes() {
    var template = service.template(drafts(), "Evaluá la autonomía <prompt_docente>", 4);

    assertThat(template.schemaVersion()).isEqualTo(1);
    assertThat(template.instructionsText()).contains("4 casos").contains("autonomia, claridad")
        .contains("Evaluá la autonomía").doesNotContain("<prompt_docente>").doesNotContain("{{");
    JsonNode json = template.jsonTemplate();
    assertThat(json.get("dimensions")).hasSize(2);
    assertThat(json.at("/dimensions/0/levels/low/reference_score").isNull()).isTrue();
    assertThat(json.get("golden_cases")).hasSize(4);
    assertThat(json.at("/golden_cases/3/level_hint").asText()).isEqualTo("LOW");
    assertThat(json.at("/golden_cases/0/reference_scores").has("claridad")).isTrue();
    assertThat(json.toString()).doesNotContain("\"id\"").doesNotContain("revision").doesNotContain("author");
  }

  @Test
  void theTemplateRejectsABadCaseCountOrPrompt() {
    assertThatThrownBy(() -> service.template(drafts(), "x", 13)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> service.template(drafts(), " ", 3)).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void aPasteWrappedInMarkdownIsReadAndNormalized() {
    String pasted = "Acá va:\n```json\n" + bundle(3) + "\n```";

    var result = service.validate(pasted, drafts());

    assertThat(result.valid()).isTrue();
    assertThat(result.errors()).isEmpty();
    assertThat(result.bundle().at("/provenance/origin").asText()).isEqualTo("EXTERNAL_AI");
    assertThat(result.bundle().at("/dimensions/0/name").asText()).isEqualTo("Autonomía");
  }

  @Test
  void aBrokenPasteReturnsItsErrorsWithoutThrowing() {
    var notJson = service.validate("esto no es json", drafts());
    assertThat(notJson.valid()).isFalse();
    assertThat(notJson.errors()).extracting(e -> e.code()).containsExactly(ExternalBundleService.NOT_JSON);
    assertThat(notJson.bundle()).isNull();

    var empty = service.validate(" ", drafts());
    assertThat(empty.errors()).extracting(e -> e.code()).containsExactly(BundleReader.OUT_OF_RANGE);
    assertThat(service.validate(null, drafts()).valid()).isFalse();

    properties.setMaxPasteChars(10);
    assertThat(service.validate(bundle(3).toString(), drafts()).valid()).isFalse();
  }

  @Test
  void aPasteThatBreaksARuleSaysWhere() {
    var root = bundle(3);
    ((com.fasterxml.jackson.databind.node.ObjectNode) root.withArray("golden_cases").get(0))
        .withObject("reference_scores").put("claridad", 150);

    var result = service.validate(root.toString(), drafts());

    assertThat(result.valid()).isFalse();
    assertThat(result.errors()).extracting(e -> e.path())
        .containsExactly("golden_cases[0].reference_scores.claridad");
  }
}

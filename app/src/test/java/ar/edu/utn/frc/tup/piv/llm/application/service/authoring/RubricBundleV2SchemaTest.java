package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import static ar.edu.utn.frc.tup.piv.llm.application.service.authoring.BundleFixtures.MAPPER;
import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleValidation;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricBundle;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricBundleV2;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricSpecs;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import org.junit.jupiter.api.Test;

/** El esquema publicado de la v2 declara los mismos campos obligatorios que el validador (sin librería de JSON
 * Schema en el proyecto, la coherencia se verifica comparando campos) y los ejemplos pasan el validador. */
class RubricBundleV2SchemaTest {

  private static JsonNode resource(String path) {
    try (InputStream in = RubricBundleV2SchemaTest.class.getResourceAsStream(path)) {
      return MAPPER.readTree(in);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private static JsonNode schema() {
    return resource("/bundle/rubric-bundle-v2.schema.json");
  }

  private static List<String> names(JsonNode node) {
    List<String> names = new ArrayList<>();
    Iterator<String> fields = node.fieldNames();
    fields.forEachRemaining(names::add);
    return names;
  }

  private static List<String> texts(JsonNode array) {
    List<String> out = new ArrayList<>();
    array.forEach(item -> out.add(item.asText()));
    return out;
  }

  @Test
  void theRootRequiredFieldsAreTheOnesTheValidatorRequires() {
    // "kind" lo completa la plataforma con lo que el docente eligió calibrar: el esquema no lo exige.
    List<String> required = new ArrayList<>(RubricBundleV2Reader.REQUIRED_ROOT);
    required.remove("kind");
    assertThat(texts(schema().get("required"))).containsExactlyInAnyOrderElementsOf(required);
  }

  @Test
  void dimensionsAreRequiredOnlyForACourseInTheSchemaToo() {
    JsonNode all = schema().get("allOf");

    assertThat(all.get(1).at("/if/properties/kind/const").asText()).isEqualTo("COURSE");
    assertThat(texts(all.get(1).at("/then/required"))).containsExactlyElementsOf(
        RubricBundleV2Reader.REQUIRED_COURSE_ROOT);
    assertThat(schema().get("required").toString()).doesNotContain("dimensions");
  }

  @Test
  void theRootPropertiesCoverEveryFieldTheValidatorAdmits() {
    assertThat(names(schema().get("properties"))).containsExactlyInAnyOrderElementsOf(
        RubricBundleV2Reader.ROOT_FIELDS);
  }

  @Test
  void theSchemaVersionIsConstTwo() {
    assertThat(schema().at("/properties/schema_version/const").asInt()).isEqualTo(RubricBundleV2.SCHEMA_VERSION);
  }

  @Test
  void theDimensionRequiredAndAdmittedFieldsMatchTheValidator() {
    JsonNode dimension = schema().get("$defs").get("dimension");

    assertThat(texts(dimension.get("required"))).containsExactlyInAnyOrderElementsOf(
        RubricBundleV2Reader.REQUIRED_DIMENSION);
    assertThat(names(dimension.get("properties"))).containsExactlyInAnyOrderElementsOf(
        RubricBundleV2Reader.DIMENSION_FIELDS);
  }

  @Test
  void theGoldenCaseRequiredAndAdmittedFieldsMatchTheValidator() {
    JsonNode goldenCase = schema().get("$defs").get("goldenCase");

    assertThat(texts(goldenCase.get("required"))).containsExactlyInAnyOrderElementsOf(
        RubricBundleV2Reader.REQUIRED_CASE);
    assertThat(names(goldenCase.get("properties"))).containsExactlyInAnyOrderElementsOf(
        RubricBundleV2Reader.CASE_FIELDS);
  }

  @Test
  void theTurnRequiredFieldsMatchTheValidator() {
    assertThat(texts(schema().get("$defs").get("turn").get("required"))).containsExactlyInAnyOrderElementsOf(
        RubricBundleV2Reader.TURN_FIELDS);
  }

  @Test
  void theLimitsDeclaredInTheSchemaAreTheConstantsTheValidatorUses() {
    JsonNode root = schema();

    assertThat(root.at("/properties/teacher_prompt/maxLength").asInt())
        .isEqualTo(RubricBundleV2.MAX_TEACHER_PROMPT);
    assertThat(root.at("/$defs/skill/oneOf/1/properties/markdown/maxLength").asInt())
        .isEqualTo(RubricBundleV2.MAX_SKILL_MARKDOWN);
    assertThat(root.at("/properties/golden_cases/minItems").asInt()).isEqualTo(RubricBundle.MIN_CASES);
    assertThat(root.at("/properties/golden_cases/maxItems").asInt()).isEqualTo(RubricBundle.MAX_CASES);
    assertThat(root.at("/properties/dimensions/maxItems").asInt()).isEqualTo(RubricSpecs.MAX_DIMENSIONS);
  }

  @Test
  void theSchemaDeclaresBothSkillForms() {
    assertThat(schema().at("/$defs/skill/oneOf").size()).isEqualTo(2);
  }

  @Test
  void theCourseAndChallengeExamplesPassTheValidatorWithoutWarnings() {
    for (String name : List.of("rubric-bundle-v2-course.json", "rubric-bundle-v2-challenge.json")) {
      JsonNode example = resource("/bundle/" + name);

      BundleValidation result = RubricBundleValidator.validateAny(example);

      assertThat(result.errors()).as(name).isEmpty();
      assertThat(result.warnings()).as(name).isEmpty();
      assertThat(result.v2().dimensions()).as(name).hasSize(3);
      assertThat(result.v2().goldenCases()).as(name).hasSize(6);
      assertThat(names((ObjectNode) example)).as(name).allMatch(RubricBundleV2Reader.ROOT_FIELDS::contains);
    }
  }

  @Test
  void theInheritingChallengeExamplePassesTheValidatorWithoutWarnings() {
    JsonNode example = resource("/bundle/rubric-bundle-v2-challenge-inherit.json");

    BundleValidation result = RubricBundleValidator.validateAny(example);

    assertThat(result.errors()).isEmpty();
    assertThat(result.warnings()).isEmpty();
    assertThat(result.v2().inheritsRubric()).isTrue();
    assertThat(result.v2().inheritsSkills()).isTrue();
    assertThat(names((ObjectNode) example)).allMatch(RubricBundleV2Reader.ROOT_FIELDS::contains);
  }
}

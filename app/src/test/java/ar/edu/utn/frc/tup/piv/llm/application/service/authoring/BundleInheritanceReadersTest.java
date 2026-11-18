package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import static ar.edu.utn.frc.tup.piv.llm.application.service.authoring.BundleFixtures.MAPPER;
import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleSkill;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleValidation;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleViolation;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.List;
import org.junit.jupiter.api.Test;

/** KD6: un desafío puede heredar del curso la rúbrica ({@code dimensions} ausente) y las skills ({@code skills}
 * ausente); con COURSE la semántica no cambia. */
class BundleInheritanceReadersTest {

  private static ObjectNode load(String name) {
    try (InputStream in = BundleInheritanceReadersTest.class.getResourceAsStream("/bundle/" + name)) {
      return (ObjectNode) MAPPER.readTree(in);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private static ObjectNode course() {
    return load("rubric-bundle-v2-course.json");
  }

  private static ObjectNode challenge() {
    return load("rubric-bundle-v2-challenge.json");
  }

  private static ObjectNode inheriting() {
    return load("rubric-bundle-v2-challenge-inherit.json");
  }

  private static List<String> paths(List<BundleViolation> violations) {
    return violations.stream().map(v -> v.path() + "|" + v.code()).toList();
  }

  // ---- dimensions

  @Test
  void aCourseWithoutDimensionsIsAnErrorAtDimensions() {
    ObjectNode root = course();
    root.remove("dimensions");

    BundleValidation result = RubricBundleValidator.validateAny(root);

    assertThat(result.valid()).isFalse();
    assertThat(paths(result.errors())).contains("/dimensions|REQUIRED");
  }

  @Test
  void aChallengeWithoutDimensionsInheritsTheRubricAndIsValid() {
    BundleValidation result = RubricBundleValidator.validateAny(inheriting());

    assertThat(result.errors()).isEmpty();
    assertThat(result.valid()).isTrue();
    assertThat(result.v2().inheritsRubric()).isTrue();
    assertThat(result.v2().dimensions()).isEmpty();
    assertThat(result.v2().goldenCases()).hasSize(3);
    assertThat(result.v2().goldenCases().get(0).referenceScores()).containsKeys("razonamiento", "casos_borde");
  }

  @Test
  void aNullDimensionsOfAChallengeAlsoInherits() {
    ObjectNode root = inheriting();
    root.putNull("dimensions");

    assertThat(RubricBundleValidator.validateAny(root).v2().inheritsRubric()).isTrue();
  }

  @Test
  void aChallengeWithDimensionsHasItsOwnRubric() {
    BundleValidation result = RubricBundleValidator.validateAny(challenge());

    assertThat(result.valid()).isTrue();
    assertThat(result.v2().inheritsRubric()).isFalse();
    assertThat(result.v2().dimensions()).hasSize(3);
  }

  @Test
  void anEmptyDimensionsListOfAChallengeIsStillAnError() {
    ObjectNode root = inheriting();
    root.set("dimensions", MAPPER.createArrayNode());

    BundleValidation result = RubricBundleValidator.validateAny(root);

    assertThat(result.valid()).isFalse();
    assertThat(paths(result.errors())).contains("/dimensions|OUT_OF_RANGE");
  }

  @Test
  void aChallengeThatInheritsTheRubricCannotBringATeacherPrompt() {
    ObjectNode root = inheriting();
    root.put("teacher_prompt", "Instrucciones nuevas");

    BundleValidation result = RubricBundleValidator.validateAny(root);

    assertThat(paths(result.errors())).containsExactly("/teacher_prompt|TEACHER_PROMPT_WITH_INHERITED_RUBRIC");
  }

  @Test
  void theCasesOfAnInheritingChallengeStillNeedValidScoresAndTranscripts() {
    ObjectNode root = inheriting();
    ((ObjectNode) ((ObjectNode) root.get("golden_cases").get(0)).get("reference_scores")).put("razonamiento", 101);
    ((ObjectNode) root.get("golden_cases").get(1)).set("reference_scores", MAPPER.createObjectNode());

    BundleValidation result = RubricBundleValidator.validateAny(root);

    assertThat(paths(result.errors())).contains("/golden_cases/0/reference_scores/razonamiento|OUT_OF_RANGE",
        "/golden_cases/1/reference_scores|KEYS_MISMATCH");
  }

  // ---- skills

  @Test
  void skillsAbsentInheritForAChallengeAndMeanNoneForACourse() {
    ObjectNode challenge = inheriting();
    ObjectNode course = course();
    course.remove("skills");

    BundleValidation forChallenge = RubricBundleValidator.validateAny(challenge);
    BundleValidation forCourse = RubricBundleValidator.validateAny(course);

    assertThat(forChallenge.v2().inheritsSkills()).isTrue();
    assertThat(forChallenge.v2().skills()).isEmpty();
    assertThat(forCourse.v2().inheritsSkills()).isFalse();
    assertThat(forCourse.v2().skills()).isEmpty();
  }

  @Test
  void anEmptySkillsListMeansNoneAndDoesNotInherit() {
    ObjectNode root = inheriting();
    root.set("skills", MAPPER.createArrayNode());

    BundleValidation result = RubricBundleValidator.validateAny(root);

    assertThat(result.valid()).isTrue();
    assertThat(result.v2().inheritsSkills()).isFalse();
    assertThat(result.v2().skills()).isEmpty();
  }

  @Test
  void aSkillsListReplacesTheInheritedOnes() {
    ObjectNode root = inheriting();
    ArrayNode list = MAPPER.createArrayNode();
    list.addObject().put("key", "evaluacion-de-codigo");
    list.addObject().put("name", "Guía").put("markdown", "# Guía");
    root.set("skills", list);

    BundleValidation result = RubricBundleValidator.validateAny(root);

    assertThat(result.v2().inheritsSkills()).isFalse();
    assertThat(result.v2().skills()).containsExactly(new BundleSkill.CatalogRef("evaluacion-de-codigo"),
        new BundleSkill.Inline("Guía", "# Guía"));
  }

  @Test
  void aNullSkillsCountsAsAbsent() {
    ObjectNode root = inheriting();
    root.putNull("skills");

    assertThat(RubricBundleValidator.validateAny(root).v2().inheritsSkills()).isTrue();
  }

  @Test
  void theReadersTellGivenFromAbsent() {
    JsonNode empty = MAPPER.createArrayNode();

    assertThat(BundleSkillsReader.given(null)).isFalse();
    assertThat(BundleSkillsReader.given(MAPPER.nullNode())).isFalse();
    assertThat(BundleSkillsReader.given(empty)).isTrue();
    var issues = new BundleIssues();
    var absent = BundleDimensionsReader.read(issues, null, true);
    assertThat(absent.inherited()).isTrue();
    assertThat(issues.errorCount()).isZero();
    var required = BundleDimensionsReader.read(issues, null, false);
    assertThat(required.inherited()).isFalse();
    assertThat(issues.errorCount()).isEqualTo(1);
  }

  @Test
  void anInstitutionalTemplateCannotInheritTheRubricOfACourse() {
    var service = new InstitutionalBundleDraftService(null, null);

    BundleValidation result = service.validate(inheriting());

    assertThat(result.valid()).isFalse();
    assertThat(paths(result.errors())).containsExactly("/dimensions|REQUIRED");
    assertThat(service.validate(challenge()).valid()).isTrue();
  }
}

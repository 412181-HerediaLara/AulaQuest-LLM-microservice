package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import static ar.edu.utn.frc.tup.piv.llm.application.service.authoring.BundleFixtures.MAPPER;
import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleKind;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleSkill;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleValidation;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleViolation;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.ReferenceScoreSource;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricBundle;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricBundleV2;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** El bundle v2 se valida desde cero: errores y avisos con ruta JSON pointer, todos juntos, y la v1 sigue igual. */
class RubricBundleV2ValidatorTest {
  /** Id del desafío del ejemplo. */
  private static final String CHALLENGE_ID = "b3c1f0a2-6d4e-4f8a-9b7c-2e5d1a3f4c60";

  private static ObjectNode load(String name) {
    try (InputStream in = RubricBundleV2ValidatorTest.class.getResourceAsStream("/bundle/" + name)) {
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

  private static ObjectNode dim(ObjectNode root, int i) {
    return (ObjectNode) root.get("dimensions").get(i);
  }

  private static ObjectNode caseAt(ObjectNode root, int i) {
    return (ObjectNode) root.get("golden_cases").get(i);
  }

  private static ObjectNode scores(ObjectNode root, int i) {
    return (ObjectNode) caseAt(root, i).get("reference_scores");
  }

  private static List<String> keys(List<BundleViolation> violations) {
    return violations.stream().map(v -> v.path() + "|" + v.code()).toList();
  }

  // Un set de 3 a 5 casos se acepta con un aviso de niveles por criterio (decisión 13): acá no es el tema.
  private static List<BundleViolation> notices(BundleValidation result) {
    return result.warnings().stream().filter(v -> !"LEVELS_INCOMPLETE".equals(v.code())).toList();
  }

  private static String message(BundleValidation result, String path) {
    return result.errors().stream().filter(v -> v.path().equals(path)).findFirst().orElseThrow().message();
  }

  @Test
  void theCourseExampleIsValidWithoutErrorsOrWarnings() {
    BundleValidation result = RubricBundleValidator.validateAny(course());

    assertThat(result.errors()).isEmpty();
    assertThat(notices(result)).isEmpty();
    assertThat(result.warnings()).isEmpty();
    assertThat(result.valid()).isTrue();
    RubricBundleV2 bundle = result.v2();
    assertThat(bundle.kind()).isEqualTo(BundleKind.COURSE);
    assertThat(bundle.challengeId()).isNull();
    assertThat(bundle.context()).containsEntry("course_name", "Programación I");
    assertThat(bundle.teacherPrompt()).startsWith("Valorá");
    assertThat(bundle.skills()).containsExactly(new BundleSkill.CatalogRef("tutoria-socratica"),
        new BundleSkill.Inline("Tono del tutor", "# Tono\n\nRespondé con preguntas guía antes de dar pistas concretas."));
    assertThat(bundle.keys()).containsExactly("autonomia", "claridad", "precision_tecnica");
    assertThat(bundle.dimensions()).allSatisfy(d -> assertThat(d.anchors()).isNotNull());
    assertThat(bundle.dimensions().get(1).anchors().high().referenceScore()).isEqualTo(90);
    assertThat(bundle.goldenCases()).hasSize(6);
    assertThat(bundle.goldenCases().get(1).scoreSources())
        .containsEntry("autonomia", ReferenceScoreSource.TARGET)
        .containsEntry("claridad", ReferenceScoreSource.TEACHER);
    assertThat(bundle.goldenCases().get(0).scoreJustifications().get("claridad"))
        .isEqualTo(BundleCasesReader.DEFAULT_JUSTIFICATION);
    assertThat(bundle.goldenCases().get(0).challengeContext()).isNull();
  }

  @Test
  void theChallengeExampleCarriesItsIdAndTheCaseContext() {
    BundleValidation result = RubricBundleValidator.validateAny(challenge());

    assertThat(result.valid()).isTrue();
    assertThat(notices(result)).isEmpty();
    RubricBundleV2 bundle = result.v2();
    assertThat(bundle.kind()).isEqualTo(BundleKind.CHALLENGE);
    assertThat(bundle.challengeId()).isEqualTo(UUID.fromString(CHALLENGE_ID));
    assertThat(bundle.goldenCases()).allSatisfy(c -> assertThat(c.challengeContext()).startsWith("Implementar"));
  }

  @Test
  void challengeWithoutChallengeIdIsAnError() {
    ObjectNode root = challenge();
    root.remove("challenge_id");

    assertThat(keys(RubricBundleValidator.validateAny(root).errors()))
        .containsExactly("/challenge_id|CHALLENGE_ID_REQUIRED");
  }

  @Test
  void courseWithChallengeIdIsAnError() {
    ObjectNode root = course();
    root.put("challenge_id", CHALLENGE_ID);

    assertThat(keys(RubricBundleValidator.validateAny(root).errors()))
        .containsExactly("/challenge_id|CHALLENGE_ID_NOT_ALLOWED");
  }

  @Test
  void challengeIdMustBeAUuid() {
    ObjectNode root = challenge();
    root.put("challenge_id", "no-es-un-uuid");

    assertThat(keys(RubricBundleValidator.validateAny(root).errors())).containsExactly("/challenge_id|INVALID_VALUE");
  }

  @Test
  void kindIsRequiredAndMustBeCourseOrChallenge() {
    ObjectNode missing = course();
    missing.remove("kind");
    ObjectNode unknown = course();
    unknown.put("kind", "EXAMEN");

    assertThat(keys(RubricBundleValidator.validateAny(missing).errors())).contains("/kind|REQUIRED");
    BundleValidation result = RubricBundleValidator.validateAny(unknown);
    assertThat(keys(result.errors())).containsExactly("/kind|INVALID_VALUE");
    assertThat(message(result, "/kind")).contains("COURSE o CHALLENGE").contains("EXAMEN");
  }

  @Test
  void unknownFieldsAreWarningsThatNameTheirPathAndDoNotBlockTheBundle() {
    ObjectNode root = course();
    root.put("extra", "x");
    dim(root, 0).put("foo", 1);
    caseAt(root, 0).put("bar", true);
    scores(root, 0).put("zzz", 5);

    BundleValidation result = RubricBundleValidator.validateAny(root);

    assertThat(result.valid()).isTrue();
    assertThat(keys(notices(result))).contains("/extra|UNKNOWN_FIELD", "/dimensions/0/foo|UNKNOWN_FIELD",
        "/golden_cases/0/bar|UNKNOWN_FIELD", "/golden_cases/0/reference_scores/zzz|UNKNOWN_FIELD");
  }

  @Test
  void aMissingScoreSourceWarnsAndEveryScoreCountsAsTeacher() {
    ObjectNode root = course();
    caseAt(root, 0).remove("score_source");

    BundleValidation result = RubricBundleValidator.validateAny(root);

    assertThat(result.valid()).isTrue();
    assertThat(keys(notices(result))).containsExactly("/golden_cases/0/score_source|SCORE_SOURCE_MISSING");
    assertThat(result.v2().goldenCases().get(0).scoreSources()).containsOnly(
        java.util.Map.entry("autonomia", ReferenceScoreSource.TEACHER),
        java.util.Map.entry("claridad", ReferenceScoreSource.TEACHER),
        java.util.Map.entry("precision_tecnica", ReferenceScoreSource.TEACHER));
  }

  @Test
  void aScoreSourceValueOutsideTheThreeOriginsIsAnError() {
    ObjectNode root = course();
    ((ObjectNode) caseAt(root, 0).get("score_source")).put("autonomia", "ADIVINADO");

    assertThat(keys(RubricBundleValidator.validateAny(root).errors()))
        .containsExactly("/golden_cases/0/score_source/autonomia|INVALID_VALUE");
  }

  @Test
  void aScoreSourceMissingAKeyIsAnErrorWithItsPath() {
    ObjectNode root = course();
    ((ObjectNode) caseAt(root, 0).get("score_source")).remove("claridad");

    assertThat(keys(RubricBundleValidator.validateAny(root).errors()))
        .containsExactly("/golden_cases/0/score_source/claridad|REQUIRED");
  }

  @Test
  void weightsThatDoNotSumTo100AreNormalizedWithAWarning() {
    ObjectNode root = course();
    dim(root, 0).put("weight", 25);
    dim(root, 1).put("weight", 15);
    dim(root, 2).put("weight", 20);

    BundleValidation result = RubricBundleValidator.validateAny(root);

    assertThat(result.valid()).isTrue();
    assertThat(keys(notices(result))).containsExactly("/dimensions|WEIGHTS_NORMALIZED");
    List<BigDecimal> weights = result.v2().dimensions().stream().map(RubricBundleV2.Dimension::weight).toList();
    assertThat(weights).containsExactly(new BigDecimal("41.67"), new BigDecimal("25.00"), new BigDecimal("33.33"));
    assertThat(weights.stream().reduce(BigDecimal.ZERO, BigDecimal::add)).isEqualByComparingTo("100");
  }

  @Test
  void theRoundingRemainderLandsInTheLastDimension() {
    ObjectNode root = course();
    dim(root, 0).put("weight", 1);
    dim(root, 1).put("weight", 1);
    dim(root, 2).put("weight", 1);

    List<BigDecimal> weights = RubricBundleValidator.validateAny(root).v2().dimensions().stream()
        .map(RubricBundleV2.Dimension::weight).toList();

    assertThat(weights).containsExactly(new BigDecimal("33.33"), new BigDecimal("33.33"), new BigDecimal("33.34"));
  }

  @Test
  void aWeightThatIsNotPositiveIsAnError() {
    ObjectNode root = course();
    dim(root, 1).put("weight", 0);

    assertThat(keys(RubricBundleValidator.validateAny(root).errors()))
        .contains("/dimensions/1/weight|OUT_OF_RANGE");
  }

  @Test
  void dimensionKeysMustBeSnakeCaseOfTwoToFortyChars() {
    ObjectNode accented = course();
    dim(accented, 0).put("key", "Autonomía");
    ObjectNode tooShort = course();
    dim(tooShort, 0).put("key", "a");

    assertThat(keys(RubricBundleValidator.validateAny(accented).errors())).contains("/dimensions/0/key|INVALID_VALUE");
    assertThat(keys(RubricBundleValidator.validateAny(tooShort).errors())).contains("/dimensions/0/key|INVALID_VALUE");
  }

  @Test
  void duplicatedDimensionKeysAreAnError() {
    ObjectNode root = course();
    dim(root, 1).put("key", "autonomia");

    assertThat(keys(RubricBundleValidator.validateAny(root).errors())).contains("/dimensions/1/key|KEYS_DUPLICATED");
  }

  @Test
  void theLevelsOfADimensionMustBeOrdered() {
    ObjectNode root = course();
    ((ObjectNode) dim(root, 0).get("levels").get("low")).put("reference_score", 95);

    assertThat(keys(RubricBundleValidator.validateAny(root).errors())).containsExactly("/dimensions/0/levels|LEVELS_NOT_ORDERED");
  }

  @Test
  void aDimensionWithoutLevelsIsAnErrorAtItsPathWithTheRequiredMessage() {
    ObjectNode root = course();
    dim(root, 1).remove("levels");

    BundleValidation result = RubricBundleValidator.validateAny(root);

    assertThat(result.valid()).isFalse();
    assertThat(keys(result.errors())).containsExactly("/dimensions/1/levels|REQUIRED");
    assertThat(message(result, "/dimensions/1/levels")).isEqualTo("La dimensión 'claridad' necesita los tres niveles"
        + " (bajo, medio y alto), cada uno con conducta y ejemplo");
  }

  @Test
  void aLevelWithoutExampleIsAnErrorAtItsFullPath() {
    ObjectNode root = course();
    ((ObjectNode) dim(root, 0).get("levels").get("medium")).remove("example");

    assertThat(keys(RubricBundleValidator.validateAny(root).errors()))
        .containsExactly("/dimensions/0/levels/medium/example|REQUIRED");
  }

  @Test
  void aLevelWithoutReferenceScoreWarnsWithItsPathAndUsesTheInstitutionalDefault() {
    ObjectNode root = course();
    ((ObjectNode) dim(root, 0).get("levels").get("low")).remove("reference_score");

    BundleValidation result = RubricBundleValidator.validateAny(root);

    assertThat(result.errors()).isEmpty();
    assertThat(result.valid()).isTrue();
    assertThat(keys(notices(result)))
        .containsExactly("/dimensions/0/levels/low/reference_score|REFERENCE_SCORE_DEFAULTED");
    assertThat(result.v2().dimensions().get(0).anchors().low().referenceScore()).isEqualTo(25);
    assertThat(result.v2().dimensions().get(0).anchors().medium().referenceScore()).isEqualTo(60);
    assertThat(result.v2().dimensions().get(0).anchors().high().referenceScore()).isEqualTo(90);
  }

  @Test
  void aSkillMustHaveExactlyOneForm() {
    ObjectNode root = course();
    ArrayNode skills = (ArrayNode) root.get("skills");
    skills.addObject().put("key", "x").put("name", "y").put("markdown", "z");
    skills.addObject();

    assertThat(keys(RubricBundleValidator.validateAny(root).errors()))
        .containsExactly("/skills/2|SKILL_SHAPE", "/skills/3|SKILL_SHAPE");
  }

  @Test
  void aCatalogKeyIsNotCheckedHereBecauseTheCatalogOwnsIt() {
    ObjectNode root = course();
    ((ArrayNode) root.get("skills")).addObject().put("key", "clave-que-no-existe");

    assertThat(RubricBundleValidator.validateAny(root).valid()).isTrue();
  }

  @Test
  void anInlineSkillHasItsOwnMarkdownLimit() {
    ObjectNode root = course();
    ((ObjectNode) root.get("skills").get(1)).put("markdown", "a".repeat(4001));

    assertThat(keys(RubricBundleValidator.validateAny(root).errors())).containsExactly("/skills/1/markdown|TOO_LONG");
  }

  @Test
  void theInlineSkillsTotalIsCappedAtTwelveThousandChars() {
    ObjectNode atTheCap = challenge();
    ArrayNode skills = (ArrayNode) atTheCap.get("skills");
    for (int i = 0; i < 3; i++) {
      skills.addObject().put("name", "s" + i).put("markdown", "a".repeat(4000));
    }
    ObjectNode overTheCap = challenge();
    ArrayNode more = (ArrayNode) overTheCap.get("skills");
    for (int i = 0; i < 4; i++) {
      more.addObject().put("name", "s" + i).put("markdown", "a".repeat(4000));
    }

    assertThat(RubricBundleValidator.validateAny(atTheCap).valid()).isTrue();
    assertThat(keys(RubricBundleValidator.validateAny(overTheCap).errors())).contains("/skills|OUT_OF_RANGE");
  }

  @Test
  void theTeacherPromptHasAnEightThousandCharLimit() {
    ObjectNode root = course();
    root.put("teacher_prompt", "a".repeat(8001));

    assertThat(keys(RubricBundleValidator.validateAny(root).errors())).containsExactly("/teacher_prompt|TOO_LONG");
  }

  @Test
  void contextValuesMustBeTextAndAreKeptAsWritten() {
    ObjectNode root = course();
    ((ObjectNode) root.get("context")).put("course_name", 3);

    assertThat(keys(RubricBundleValidator.validateAny(root).errors())).containsExactly("/context/course_name|INVALID_TYPE");
    assertThat(RubricBundleValidator.validateAny(course()).v2().context()).containsEntry("course_name", "Programación I");
  }

  @Test
  void aReferenceScoreOutOfRangeNamesThePathTheCaseAndTheValue() {
    ObjectNode root = course();
    scores(root, 2).put("claridad", 120);

    BundleValidation result = RubricBundleValidator.validateAny(root);

    assertThat(keys(result.errors())).containsExactly("/golden_cases/2/reference_scores/claridad|OUT_OF_RANGE");
    assertThat(message(result, "/golden_cases/2/reference_scores/claridad"))
        .isEqualTo("La nota de 'claridad' del caso 3 tiene que ser un número entre 0 y 100; llegó 120");
  }

  @Test
  void aCaseWithoutAScoreForEveryDimensionIsAnError() {
    ObjectNode root = course();
    scores(root, 0).remove("precision_tecnica");

    assertThat(keys(RubricBundleValidator.validateAny(root).errors()))
        .containsExactly("/golden_cases/0/reference_scores|KEYS_MISMATCH");
  }

  @Test
  void aReferenceScoreMustBeAWholeNumber() {
    ObjectNode root = course();
    scores(root, 1).put("autonomia", 50.5);

    assertThat(keys(RubricBundleValidator.validateAny(root).errors()))
        .containsExactly("/golden_cases/1/reference_scores/autonomia|INVALID_TYPE");
  }

  // Doce casos: notas que caen en el nivel bajo, medio o alto de las anclas de la rúbrica del curso.
  private static ObjectNode twelve(int... levelScores) {
    ObjectNode root = course();
    ArrayNode cases = (ArrayNode) root.get("golden_cases");
    while (cases.size() < 12) {
      cases.add(caseAt(course(), 0));
    }
    for (int i = 0; i < 12; i++) {
      int score = levelScores[i % levelScores.length];
      ObjectNode target = scores(root, i);
      for (String key : fieldNames(target)) {
        target.put(key, score);
      }
    }
    return root;
  }

  private static List<String> fieldNames(ObjectNode node) {
    List<String> names = new java.util.ArrayList<>();
    node.fieldNames().forEachRemaining(names::add);
    return names;
  }

  @Test
  void twelveCasesPassOnlyWithOneCasePerLevel() {
    assertThat(keys(RubricBundleValidator.validateAny(twelve(20, 60, 90)).errors())).isEmpty();
    assertThat(keys(RubricBundleValidator.validateAny(twelve(20, 60)).errors()))
        .containsOnly("/golden_cases|LEVELS_MISSING");
  }

  @Test
  void theCaseCountIsBetweenThreeAndTwelve() {
    ObjectNode few = course();
    ArrayNode kept = (ArrayNode) few.get("golden_cases");
    while (kept.size() > 2) {
      kept.remove(kept.size() - 1);
    }
    ObjectNode many = course();
    ArrayNode cases = (ArrayNode) many.get("golden_cases");
    for (int i = 0; i < 10; i++) {
      cases.add(caseAt(course(), 0));
    }

    assertThat(keys(RubricBundleValidator.validateAny(few).errors())).containsExactly("/golden_cases|OUT_OF_RANGE");
    assertThat(keys(RubricBundleValidator.validateAny(many).errors())).containsExactly("/golden_cases|OUT_OF_RANGE");
    assertThat(RubricBundle.MIN_CASES).isEqualTo(3);
  }

  @Test
  void aTranscriptNeedsAStudentAndATutor() {
    ObjectNode root = course();
    ArrayNode transcript = (ArrayNode) caseAt(root, 0).get("transcript");
    ((ObjectNode) transcript.get(1)).put("role", "STUDENT");

    assertThat(keys(RubricBundleValidator.validateAny(root).errors()))
        .containsExactly("/golden_cases/0/transcript|ROLES_MISSING");
  }

  @Test
  void aBlankOrMissingJustificationFallsBackToTheDefaultText() {
    ObjectNode root = course();
    ((ObjectNode) caseAt(root, 0).get("score_justifications")).put("claridad", "   ");

    BundleValidation result = RubricBundleValidator.validateAny(root);

    assertThat(result.valid()).isTrue();
    assertThat(result.v2().goldenCases().get(0).scoreJustifications())
        .containsEntry("claridad", BundleCasesReader.DEFAULT_JUSTIFICATION)
        .containsEntry("autonomia", "No intentó nada antes de pedir la solución.");
  }

  @Test
  void aLevelHintOutsideTheThreeLevelsIsAnError() {
    ObjectNode root = course();
    caseAt(root, 0).put("level_hint", "NIVEL_RARO");

    assertThat(keys(RubricBundleValidator.validateAny(root).errors()))
        .containsExactly("/golden_cases/0/level_hint|INVALID_VALUE");
  }

  @Test
  void theChallengeContextOfACaseHasItsOwnLimit() {
    ObjectNode root = challenge();
    caseAt(root, 0).put("challenge_context", "a".repeat(4001));

    assertThat(keys(RubricBundleValidator.validateAny(root).errors()))
        .containsExactly("/golden_cases/0/challenge_context|TOO_LONG");
  }

  @Test
  void oneRunCollectsEveryErrorAtOnce() {
    ObjectNode root = course();
    root.remove("kind");
    dim(root, 0).put("weight", 0);
    scores(root, 1).put("autonomia", 500);
    ((ArrayNode) root.get("skills")).addObject();

    List<String> found = keys(RubricBundleValidator.validateAny(root).errors());

    assertThat(found).contains("/kind|REQUIRED", "/dimensions/0/weight|OUT_OF_RANGE",
        "/golden_cases/1/reference_scores/autonomia|OUT_OF_RANGE", "/skills/2|SKILL_SHAPE");
    assertThat(found).hasSizeGreaterThanOrEqualTo(4);
  }

  @Test
  void theVersionOneBundleStillGoesThroughTheSameValidatorUnchanged() {
    BundleValidation result = RubricBundleValidator.validateAny(BundleFixtures.bundle(3));

    assertThat(result.valid()).isTrue();
    assertThat(result.v1()).isNotNull();
    assertThat(result.v2()).isNull();
    assertThat(notices(result)).isEmpty();
  }

  @Test
  void theVersionOneErrorsKeepTheirOwnDottedPaths() {
    BundleValidation result = RubricBundleValidator.validateAny(BundleFixtures.bundle(2));

    assertThat(result.valid()).isFalse();
    assertThat(result.errors()).isNotEmpty();
    assertThat(result.errors()).allSatisfy(v -> assertThat(v.path()).doesNotStartWith("/"));
  }

  @Test
  void anUnknownVersionOrAMissingVersionIsRejectedWithItsPath() {
    ObjectNode unknown = course();
    unknown.put("schema_version", 3);
    ObjectNode missing = course();
    missing.remove("schema_version");

    BundleValidation wrong = RubricBundleValidator.validateAny(unknown);
    assertThat(keys(wrong.errors())).containsExactly("/schema_version|RUBRIC_BUNDLE_SCHEMA_UNSUPPORTED");
    assertThat(message(wrong, "/schema_version")).isEqualTo("Solo se admiten las versiones 1 y 2 de schema_version");
    assertThat(keys(RubricBundleValidator.validateAny(missing).errors())).containsExactly("/schema_version|REQUIRED");
  }

  @Test
  void aProvenanceBlockIsAcceptedAndDoesNotWarn() {
    ObjectNode root = course();
    root.putObject("provenance").put("origin", "EXTERNAL_AI").put("model", "lo-que-sea");

    BundleValidation result = RubricBundleValidator.validateAny(root);

    assertThat(result.valid()).isTrue();
    assertThat(notices(result)).isEmpty();
  }
}

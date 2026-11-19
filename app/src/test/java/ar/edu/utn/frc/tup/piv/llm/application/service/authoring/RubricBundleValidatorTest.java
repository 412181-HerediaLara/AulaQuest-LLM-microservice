package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import static ar.edu.utn.frc.tup.piv.llm.application.service.authoring.BundleFixtures.bundle;
import static ar.edu.utn.frc.tup.piv.llm.application.service.authoring.BundleFixtures.drafts;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleViolation;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidRubricBundleException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricAuthoringOrigin;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricBundle;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

/** El bundle se revalida desde cero y cada error trae su ruta exacta. */
class RubricBundleValidatorTest {
  private static final RubricBundle.Provenance PROVENANCE =
      new RubricBundle.Provenance(RubricAuthoringOrigin.EXTERNAL_AI, null, null);

  private static List<BundleViolation> errors(ObjectNode root) {
    try {
      RubricBundleValidator.validate(root, PROVENANCE);
    } catch (InvalidRubricBundleException e) {
      return e.violations();
    }
    return List.of();
  }

  private static List<String> paths(Consumer<ObjectNode> change) {
    ObjectNode root = bundle(3);
    change.accept(root);
    return errors(root).stream().map(v -> v.path() + ":" + v.code()).toList();
  }

  private static ObjectNode dim(ObjectNode root, int i) {
    return (ObjectNode) root.get("dimensions").get(i);
  }

  private static ObjectNode goldenCase(ObjectNode root, int i) {
    return (ObjectNode) root.get("golden_cases").get(i);
  }

  @Test
  void aValidBundleKeepsDimensionsCasesAndProvenanceAndRoundTrips() {
    ObjectNode root = bundle(5);
    root.putObject("provenance").put("origin", "x").put("model", "m");
    goldenCase(root, 0).withArray("transcript").addObject().put("role", "STUDENT")
        .put("content", "mi mail es ana@x.com <rubrica>");

    RubricBundle result = RubricBundleValidator.validate(root, PROVENANCE);

    assertThat(result.keys()).containsExactly("autonomia", "claridad");
    assertThat(result.goldenCases()).hasSize(5);
    assertThat(result.provenance()).isEqualTo(PROVENANCE);
    assertThat(result.goldenCases().get(0).transcript().get(2).content())
        .contains("[REDACTED_EMAIL]").doesNotContain("<rubrica>");
    JsonNode written = RubricBundleJson.write(result);
    assertThat(written.at("/provenance/origin").asText()).isEqualTo("EXTERNAL_AI");
    assertThat(RubricBundleValidator.validate(written, PROVENANCE).dimensions()).isEqualTo(result.dimensions());
  }

  @Test
  void writesNullOriginAndNoProvenanceWhenMissing() {
    RubricBundle noOrigin = RubricBundleValidator.validate(bundle(3), new RubricBundle.Provenance(null, "v", null));
    assertThat(RubricBundleJson.write(noOrigin).at("/provenance/origin").isNull()).isTrue();
    RubricBundle none = RubricBundleValidator.validate(bundle(3), null);
    assertThat(RubricBundleJson.write(none).has("provenance")).isFalse();
  }

  @Test
  void blankOrNullJustificationsUseDefaultFallback() {
    ObjectNode root = bundle(3);
    goldenCase(root, 0).with("score_justifications").put("claridad", "");
    goldenCase(root, 1).with("score_justifications").putNull("autonomia");

    RubricBundle result = RubricBundleValidator.validate(root, PROVENANCE);

    assertThat(result.goldenCases().get(0).scoreJustifications().get("claridad"))
        .isEqualTo(BundleCasesReader.DEFAULT_JUSTIFICATION);
    assertThat(result.goldenCases().get(1).scoreJustifications().get("autonomia"))
        .isEqualTo(BundleCasesReader.DEFAULT_JUSTIFICATION);
    assertThat(result.goldenCases().get(0).scoreJustifications().get("autonomia"))
        .isEqualTo("pide todo");
  }

  @Test
  void missingOrNullJustificationObjectsAndKeysUseDefaults() {
    ObjectNode root = bundle(3);
    goldenCase(root, 0).remove("score_justifications");
    goldenCase(root, 1).putNull("score_justifications");
    goldenCase(root, 2).with("score_justifications").remove("autonomia");
    var cases = RubricBundleValidator.validate(root, PROVENANCE).goldenCases();
    assertThat(cases.get(0).scoreJustifications().values()).containsOnly(BundleCasesReader.DEFAULT_JUSTIFICATION);
    assertThat(cases.get(1).scoreJustifications().values()).containsOnly(BundleCasesReader.DEFAULT_JUSTIFICATION);
    assertThat(cases.get(2).scoreJustifications().get("autonomia"))
        .isEqualTo(BundleCasesReader.DEFAULT_JUSTIFICATION);
  }

  @Test
  void rejectsAnotherSchemaVersionWithItsOwnCode() {
    for (JsonNode schema : List.of(BundleFixtures.read("2"), BundleFixtures.read("\"1\""))) {
      ObjectNode root = bundle(3);
      root.set("schema_version", schema);
      assertThatThrownBy(() -> RubricBundleValidator.validate(root, PROVENANCE))
          .isInstanceOfSatisfying(InvalidRubricBundleException.class,
              e -> assertThat(e.code()).isEqualTo(InvalidRubricBundleException.SCHEMA_UNSUPPORTED));
    }
    ObjectNode missing = bundle(3);
    missing.remove("schema_version");
    assertThatThrownBy(() -> RubricBundleValidator.validate(missing, PROVENANCE))
        .isInstanceOf(InvalidRubricBundleException.class);
  }

  @Test
  void rejectsARootThatIsNotAnObject() {
    for (JsonNode root : List.of(BundleFixtures.read("[]"), BundleFixtures.read("null"))) {
      assertThatThrownBy(() -> RubricBundleValidator.validate(root, PROVENANCE))
          .isInstanceOfSatisfying(InvalidRubricBundleException.class,
              e -> assertThat(e.code()).isEqualTo(InvalidRubricBundleException.INVALID));
    }
    assertThatThrownBy(() -> RubricBundleValidator.validate(null, PROVENANCE))
        .isInstanceOf(InvalidRubricBundleException.class);
  }

  @Test
  void reportsUnknownFieldsEverywhere() {
    assertThat(paths(r -> r.put("extra", 1))).containsExactly("$.extra:UNKNOWN_FIELD");
    assertThat(paths(r -> r.putObject("provenance").put("x", 1))).containsExactly("provenance.x:UNKNOWN_FIELD");
    assertThat(paths(r -> dim(r, 0).put("id", 1))).containsExactly("dimensions[0].id:UNKNOWN_FIELD");
    assertThat(paths(r -> goldenCase(r, 1).put("author", "x")))
        .containsExactly("golden_cases[1].author:UNKNOWN_FIELD");
  }

  @Test
  void checksDimensionFieldsAndWeights() {
    assertThat(paths(r -> dim(r, 0).remove("name"))).containsExactly("dimensions[0].name:REQUIRED");
    assertThat(paths(r -> dim(r, 0).put("name", " "))).containsExactly("dimensions[0].name:REQUIRED");
    assertThat(paths(r -> dim(r, 0).put("name", 3))).containsExactly("dimensions[0].name:INVALID_TYPE");
    assertThat(paths(r -> dim(r, 0).put("description", "x".repeat(1001))))
        .containsExactly("dimensions[0].description:TOO_LONG");
    assertThat(paths(r -> dim(r, 0).remove("weight"))).containsExactly("dimensions[0].weight:REQUIRED");
    assertThat(paths(r -> dim(r, 0).put("weight", "60"))).containsExactly("dimensions[0].weight:INVALID_TYPE");
    assertThat(paths(r -> dim(r, 0).put("weight", 50))).containsExactly("dimensions:WEIGHTS_INVALID");
    assertThat(paths(r -> dim(r, 1).put("key", "autonomia"))).containsExactly("dimensions:DIMENSIONS_INVALID");
    assertThat(paths(r -> dim(r, 0).put("key", "Mayus"))).containsExactly("dimensions[0].key:INVALID_VALUE");
    assertThat(paths(r -> r.putArray("dimensions"))).containsExactly("dimensions:OUT_OF_RANGE");
    assertThat(paths(r -> r.put("dimensions", "x"))).containsExactly("dimensions:INVALID_TYPE");
    assertThat(paths(r -> r.remove("dimensions"))).containsExactly("dimensions:REQUIRED");
    assertThat(paths(r -> ((ArrayNode) r.get("dimensions")).set(0, BundleFixtures.read("1"))))
        .containsExactly("dimensions[0]:INVALID_TYPE");
  }

  @Test
  void checksTheThreeLevelsAndTheirOrder() {
    assertThat(paths(r -> dim(r, 0).remove("levels"))).containsExactly("dimensions[0].levels:REQUIRED");
    assertThat(paths(r -> dim(r, 0).with("levels").remove("high")))
        .containsExactly("dimensions[0].levels.high:REQUIRED");
    assertThat(paths(r -> dim(r, 0).with("levels").with("low").put("reference_score", 60)))
        .containsExactly("dimensions[0].levels:LEVELS_NOT_ORDERED");
    assertThat(paths(r -> dim(r, 0).with("levels").with("high").put("reference_score", 55)))
        .containsExactly("dimensions[0].levels:LEVELS_NOT_ORDERED");
    assertThat(paths(r -> dim(r, 0).with("levels").with("low").put("reference_score", 101)))
        .containsExactly("dimensions[0].levels.low.reference_score:OUT_OF_RANGE");
    assertThat(paths(r -> dim(r, 0).with("levels").with("low").put("reference_score", 2.5)))
        .containsExactly("dimensions[0].levels.low.reference_score:INVALID_TYPE");
    assertThat(paths(r -> dim(r, 0).with("levels").with("low").remove("reference_score")))
        .containsExactly("dimensions[0].levels.low.reference_score:REQUIRED");
    assertThat(paths(r -> dim(r, 0).with("levels").with("low").remove("behavior")))
        .containsExactly("dimensions[0].levels.low.behavior:REQUIRED");
    assertThat(paths(r -> dim(r, 0).with("levels").with("low").remove("example")))
        .containsExactly("dimensions[0].levels.low.example:REQUIRED");
  }

  // Notas que caen en el nivel bajo, medio o alto de las anclas 20/55/90 de la fixture.
  private static ObjectNode twelveCases(int... levelScores) {
    ObjectNode root = bundle(12);
    for (int i = 0; i < 12; i++) {
      int score = levelScores[i % levelScores.length];
      goldenCase(root, i).with("reference_scores").put("autonomia", score).put("claridad", score);
    }
    return root;
  }

  @Test
  void twelveCasesAreAcceptedWhenTheyCoverTheThreeLevels() {
    assertThat(RubricBundleValidator.validate(twelveCases(20, 55, 90), PROVENANCE).goldenCases()).hasSize(12);
  }

  @Test
  void moreThanFiveCasesNeedOneCasePerLevel() {
    // Un error por criterio: cada uno con su propia escala de anclas.
    assertThat(errorsFor(twelveCases(20, 55))).containsOnly("/golden_cases:LEVELS_MISSING");
    assertThat(errors(twelveCases(20, 55))).isNotEmpty().allSatisfy(error -> assertThat(error.params())
        .containsKeys("criterion", "missing"));
    assertThat(errorsFor(twelveCases(30))).containsOnly("/golden_cases:LEVELS_MISSING");
  }

  @Test
  void upToFiveCasesDoNotNeedEveryLevel() {
    assertThat(errorsFor(bundle(5))).isEmpty();
    assertThat(RubricBundleValidator.validate(bundle(5), PROVENANCE).goldenCases()).hasSize(5);
  }

  @Test
  void checksCasesCountShapeAndExactKeys() {
    assertThat(errorsFor(bundle(2))).containsExactly("golden_cases:OUT_OF_RANGE");
    assertThat(errorsFor(bundle(13))).containsExactly("golden_cases:OUT_OF_RANGE");
    assertThat(paths(r -> goldenCase(r, 0).put("level_hint", "TOP")))
        .containsExactly("golden_cases[0].level_hint:INVALID_VALUE");
    assertThat(paths(r -> goldenCase(r, 0).remove("level_hint"))).isEmpty();
    assertThat(paths(r -> goldenCase(r, 0).with("reference_scores").remove("claridad")))
        .containsExactly("golden_cases[0].reference_scores:KEYS_MISMATCH");
    assertThat(paths(r -> goldenCase(r, 0).with("reference_scores").put("extra", 3)))
        .containsExactly("golden_cases[0].reference_scores.extra:UNKNOWN_FIELD");
    assertThat(paths(r -> goldenCase(r, 0).with("reference_scores").put("claridad", -1)))
        .containsExactly("golden_cases[0].reference_scores.claridad:OUT_OF_RANGE");
    assertThat(paths(r -> goldenCase(r, 0).with("score_justifications").put("claridad", "")))
        .isEmpty();
    assertThat(paths(r -> goldenCase(r, 0).with("score_justifications").putNull("claridad")))
        .isEmpty();
    assertThat(paths(r -> goldenCase(r, 0).with("score_justifications").put("claridad", 123)))
        .containsExactly("golden_cases[0].score_justifications.claridad:INVALID_TYPE");
    assertThat(paths(r -> goldenCase(r, 0).with("score_justifications").put("claridad", "x".repeat(2001))))
        .containsExactly("golden_cases[0].score_justifications.claridad:TOO_LONG");
    assertThat(paths(r -> goldenCase(r, 0).with("score_justifications").remove("autonomia"))).isEmpty();
    assertThat(paths(r -> goldenCase(r, 0).remove("score_justifications"))).isEmpty();
    assertThat(paths(r -> goldenCase(r, 0).with("score_justifications").put("extra", "x")))
        .containsExactly("golden_cases[0].score_justifications.extra:UNKNOWN_FIELD");
    assertThat(paths(r -> ((ArrayNode) r.get("golden_cases")).set(1, BundleFixtures.read("\"x\""))))
        .containsExactly("golden_cases[1]:INVALID_TYPE");
  }

  @Test
  void checksTurnsAndRoles() {
    assertThat(paths(r -> goldenCase(r, 0).withArray("transcript").removeAll().addObject()
        .put("role", "STUDENT").put("content", "a")))
        .containsExactly("golden_cases[0].transcript:OUT_OF_RANGE");
    assertThat(paths(r -> ((ObjectNode) goldenCase(r, 0).withArray("transcript").get(1)).put("role", "STUDENT")))
        .containsExactly("golden_cases[0].transcript:ROLES_MISSING");
    assertThat(paths(r -> ((ObjectNode) goldenCase(r, 0).withArray("transcript").get(1)).put("role", "BOT")))
        .containsExactly("golden_cases[0].transcript[1].role:INVALID_VALUE");
    assertThat(paths(r -> ((ObjectNode) goldenCase(r, 0).withArray("transcript").get(1))
        .put("content", "x".repeat(2001))))
        .containsExactly("golden_cases[0].transcript[1].content:TOO_LONG");
    assertThat(paths(r -> ((ObjectNode) goldenCase(r, 0).withArray("transcript").get(1))
        .put("content", "x".repeat(2000))))
        .isEmpty();
    assertThat(paths(r -> ((ObjectNode) goldenCase(r, 0).withArray("transcript").get(1)).remove("role")))
        .containsExactly("golden_cases[0].transcript[1].role:REQUIRED");
  }

  @Test
  void reportsEveryErrorAtOnce() {
    assertThat(paths(r -> {
      goldenCase(r, 0).put("level_hint", "TOP");
      goldenCase(r, 2).with("reference_scores").put("autonomia", 300);
    })).containsExactly("golden_cases[0].level_hint:INVALID_VALUE",
        "golden_cases[2].reference_scores.autonomia:OUT_OF_RANGE");
  }

  @Test
  void againstRequestDimensionsTakesOnlyKeysAndLevelsFromThePaste() {
    ObjectNode root = bundle(3);
    dim(root, 0).put("weight", 99).put("name", "Otro nombre");

    RubricBundle result = RubricBundleValidator.validateAgainst(root, drafts(), PROVENANCE);

    assertThat(result.dimensions().get(0).name()).isEqualTo("Autonomía");
    assertThat(result.dimensions().get(0).weight()).isEqualByComparingTo("60");
    assertThat(result.dimensions().get(0).anchors().low().referenceScore()).isEqualTo(20);
  }

  @Test
  void againstRequestDimensionsRejectsUnknownMissingOrRepeatedKeys() {
    ObjectNode unknown = bundle(3);
    dim(unknown, 1).put("key", "otra");
    assertThat(errorsAgainst(unknown)).containsExactly("dimensions[1].key:KEYS_MISMATCH");
    ObjectNode repeated = bundle(3);
    dim(repeated, 1).put("key", "autonomia");
    assertThat(errorsAgainst(repeated)).containsExactly("dimensions[1].key:KEYS_MISMATCH");
    ObjectNode fewer = bundle(3);
    ((ArrayNode) fewer.get("dimensions")).remove(1);
    assertThat(errorsAgainst(fewer)).containsExactly("dimensions:OUT_OF_RANGE");
    ObjectNode badLevels = bundle(3);
    dim(badLevels, 1).remove("levels");
    assertThat(errorsAgainst(badLevels)).containsExactly("dimensions[1].levels:REQUIRED");
    ObjectNode notObject = bundle(3);
    ((ArrayNode) notObject.get("dimensions")).set(1, BundleFixtures.read("1"));
    assertThat(errorsAgainst(notObject)).containsExactly("dimensions[1]:INVALID_TYPE");
  }

  private static List<String> errorsFor(ObjectNode root) {
    return errors(root).stream().map(v -> v.path() + ":" + v.code()).toList();
  }

  private static List<String> errorsAgainst(ObjectNode root) {
    try {
      RubricBundleValidator.validateAgainst(root, drafts(), PROVENANCE);
    } catch (InvalidRubricBundleException e) {
      return e.violations().stream().map(v -> v.path() + ":" + v.code()).toList();
    }
    throw new AssertionError("se esperaba un bundle inválido");
  }
}

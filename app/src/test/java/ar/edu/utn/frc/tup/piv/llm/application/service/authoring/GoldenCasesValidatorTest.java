package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import static ar.edu.utn.frc.tup.piv.llm.application.service.authoring.BundleFixtures.MAPPER;
import static ar.edu.utn.frc.tup.piv.llm.application.service.authoring.BundleFixtures.bundle;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidRubricBundleException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricAuthoringOrigin;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricBundle;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Casos sueltos de una rúbrica publicada: mismas reglas que los del bundle completo. */
class GoldenCasesValidatorTest {
  private static final List<String> KEYS = List.of("autonomia", "claridad");
  private static final RubricBundle.Provenance PROVENANCE =
      new RubricBundle.Provenance(RubricAuthoringOrigin.EXTERNAL_AI, "v", null);

  private static ObjectNode cases(int count) {
    ObjectNode root = bundle(count);
    root.remove("dimensions");
    return root;
  }

  @Test
  void validCasesComeBackNormalizedWithTheServerProvenance() {
    var result = GoldenCasesValidator.validate(cases(3), KEYS, PROVENANCE);

    assertThat(result.goldenCases()).hasSize(3);
    assertThat(result.provenance()).isEqualTo(PROVENANCE);
    var json = RubricBundleJson.writeCases(result, KEYS);
    assertThat(json.has("dimensions")).isFalse();
    assertThat(json.get("golden_cases")).hasSize(3);
    assertThat(json.at("/golden_cases/0/reference_scores/claridad").asInt()).isEqualTo(40);
    assertThat(json.at("/provenance/origin").asText()).isEqualTo("EXTERNAL_AI");
  }

  @Test
  void aBundleThatBringsTheRubricIsRejectedBecauseOnlyTheCasesAreAsked() {
    assertThatThrownBy(() -> GoldenCasesValidator.validate(bundle(3), KEYS, PROVENANCE))
        .isInstanceOfSatisfying(InvalidRubricBundleException.class, e -> assertThat(e.violations())
            .extracting(v -> v.path()).contains("$.dimensions"));
  }

  @Test
  void anotherSchemaVersionHasItsOwnCode() {
    ObjectNode root = cases(3);
    root.put("schema_version", 2);

    assertThatThrownBy(() -> GoldenCasesValidator.validate(root, KEYS, PROVENANCE))
        .isInstanceOfSatisfying(InvalidRubricBundleException.class,
            e -> assertThat(e.code()).isEqualTo(InvalidRubricBundleException.SCHEMA_UNSUPPORTED));
  }

  @Test
  void keysThatAreNotTheRubricOnesAreReportedPerPath() {
    assertThatThrownBy(() -> GoldenCasesValidator.validate(cases(3), List.of("autonomia", "precision"), PROVENANCE))
        .isInstanceOfSatisfying(InvalidRubricBundleException.class, e -> assertThat(e.violations())
            .isNotEmpty().allSatisfy(v -> assertThat(v.path()).startsWith("golden_cases[")));
  }

  @Test
  void theNumberOfCasesAndTheShapeOfTheRootAreChecked() {
    assertThatThrownBy(() -> GoldenCasesValidator.validate(cases(2), KEYS, PROVENANCE))
        .isInstanceOfSatisfying(InvalidRubricBundleException.class, e -> assertThat(e.violations())
            .extracting(v -> v.path()).containsExactly("golden_cases"));
    assertThatThrownBy(() -> GoldenCasesValidator.validate(MAPPER.createArrayNode(), KEYS, PROVENANCE))
        .isInstanceOf(InvalidRubricBundleException.class);
    assertThatThrownBy(() -> GoldenCasesValidator.validate(null, KEYS, PROVENANCE))
        .isInstanceOf(InvalidRubricBundleException.class);
  }

  @Test
  void aProvenanceWithUnknownFieldsIsRejected() {
    ObjectNode root = cases(3);
    root.putObject("provenance").put("origin", "MANUAL").put("extra", "x");

    assertThatThrownBy(() -> GoldenCasesValidator.validate(root, KEYS, PROVENANCE))
        .isInstanceOfSatisfying(InvalidRubricBundleException.class, e -> assertThat(e.violations())
            .extracting(v -> v.path()).containsExactly("provenance.extra"));
  }
}

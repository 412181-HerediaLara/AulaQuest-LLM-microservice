package ar.edu.utn.frc.tup.piv.llm.domain.generator;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class GenerationSpecLegacyFingerprintTest {

  private static final DocumentRange NOTES =
      new DocumentRange(UUID.fromString("11111111-1111-1111-1111-111111111111"), 1, 4);

  @Test
  @DisplayName("la distribución cambia la huella, sin importar el orden de sus filas")
  void theDistributionIsPartOfTheFingerprint() {
    var type = new TypeDistribution(QuestionType.TRUE_FALSE, 1, 0, 0);
    var other = new TypeDistribution(QuestionType.OPEN_ANSWER, 0, 1, 0);
    var scope =
        new MaterialScope(java.util.List.of(new DocumentRange(java.util.UUID.randomUUID(), 1, 2)), null);
    GenerationSpec first =
        new GenerationSpec(
            GenerationKind.THEORY, PlanRequest.ofDistribution(2, java.util.List.of(type, other)), scope, null, 1L);
    GenerationSpec sameInOtherOrder =
        new GenerationSpec(
            GenerationKind.THEORY, PlanRequest.ofDistribution(2, java.util.List.of(other, type)), scope, null, 2L);
    var byPercents = PlanRequest.ofDistribution(2, java.util.List.of(type, other));
    GenerationSpec withoutDistribution =
        new GenerationSpec(
            GenerationKind.THEORY,
            new PlanRequest(2, byPercents.typePercent(), byPercents.difficultyPercent()),
            scope,
            null,
            1L);

    assertThat(sameInOtherOrder.fingerprint()).isEqualTo(first.fingerprint());
    assertThat(withoutDistribution.fingerprint()).isNotEqualTo(first.fingerprint());
  }

  @Test
  @DisplayName("la huella de las formas no depende de cómo se imprime su record")
  void theFingerprintOfTheShapesIsPinned() {
    var row =
        new TypeDistribution(
            QuestionType.MULTIPLE_CHOICE, 1, 0, 0, List.of(new ChoiceConfig(5, 2)));
    var spec =
        new GenerationSpec(
            GenerationKind.THEORY,
            PlanRequest.ofDistribution(1, List.of(row)),
            new MaterialScope(List.of(NOTES), null),
            null,
            1L);

    assertThat(spec.fingerprint()).isEqualTo("6f55244039c4150994869d6746a695c62b02e946b1df38ef27fd818bf86a37df");
  }

  @Test
  @DisplayName("sin tipos renombrados, la huella anterior es la misma que la actual")
  void legacyFingerprintEqualsTheCurrentOneWithoutRenamedTypes() {
    GenerationSpec spec =
        spec(Map.of(QuestionType.MULTIPLE_CHOICE, 60, QuestionType.TRUE_FALSE, 40));

    assertThat(spec.legacyFingerprint()).isEqualTo(spec.fingerprint());
  }

  @Test
  @DisplayName("con SHORT_ANSWER u OPEN_ANSWER en el plan, la huella anterior cambia")
  void legacyFingerprintDiffersWhenARenamedTypeIsInThePlan() {
    GenerationSpec spec =
        spec(Map.of(QuestionType.SHORT_ANSWER, 50, QuestionType.OPEN_ANSWER, 50));

    assertThat(spec.legacyFingerprint()).hasSize(64).isNotEqualTo(spec.fingerprint());
  }

  @Test
  @DisplayName("la huella anterior no depende del orden de los porcentajes")
  void legacyFingerprintDoesNotDependOnTheOrderOfThePercents() {
    GenerationSpec first =
        spec(Map.of(QuestionType.SHORT_ANSWER, 50, QuestionType.OPEN_ANSWER, 50));
    GenerationSpec reordered =
        spec(Map.of(QuestionType.OPEN_ANSWER, 50, QuestionType.SHORT_ANSWER, 50));

    assertThat(reordered.legacyFingerprint()).isEqualTo(first.legacyFingerprint());
  }

  private static GenerationSpec spec(Map<QuestionType, Integer> types) {
    var plan = new PlanRequest(10, types, Map.of(Difficulty.EASY, 100));
    var scope = new MaterialScope(List.of(NOTES), "normalización");
    return new GenerationSpec(GenerationKind.THEORY, plan, scope, "sin código", 1L);
  }
}

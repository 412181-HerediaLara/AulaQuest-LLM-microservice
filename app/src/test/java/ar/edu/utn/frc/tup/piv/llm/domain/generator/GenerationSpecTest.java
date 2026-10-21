package ar.edu.utn.frc.tup.piv.llm.domain.generator;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class GenerationSpecTest {

  private static final DocumentRange NOTES = new DocumentRange(UUID.randomUUID(), 1, 4);

  @Test
  void fingerprintIsStableAndIgnoresTheSeed() {
    GenerationSpec first = GenerationFixtures.spec(NOTES);
    GenerationSpec otherSeed =
        new GenerationSpec(first.kind(), first.plan(), first.scope(), first.instructions(), 7L);

    assertThat(first.fingerprint()).hasSize(64).isEqualTo(otherSeed.fingerprint());
  }

  @Test
  void fingerprintDoesNotDependOnTheOrderOfThePercentMaps() {
    GenerationSpec first = GenerationFixtures.spec(NOTES);
    var reordered =
        new PlanRequest(
            10,
            Map.of(
                QuestionType.OPEN_ANSWER, 20,
                QuestionType.TRUE_FALSE, 20,
                QuestionType.MULTIPLE_CHOICE, 60),
            Map.of(Difficulty.MEDIUM, 100));
    GenerationSpec second =
        new GenerationSpec(first.kind(), reordered, first.scope(), first.instructions(), 1L);

    assertThat(second.fingerprint()).isEqualTo(first.fingerprint());
  }

  @Test
  void fingerprintChangesWithAnyContentOfTheRequest() {
    GenerationSpec base = GenerationFixtures.spec(NOTES);
    String fingerprint = base.fingerprint();

    assertThat(withKind(base, GenerationKind.PRACTICAL).fingerprint()).isNotEqualTo(fingerprint);
    assertThat(withTotal(base, 11).fingerprint()).isNotEqualTo(fingerprint);
    assertThat(withScope(base, new MaterialScope(List.of(NOTES), "arboles")).fingerprint())
        .isNotEqualTo(fingerprint);
    assertThat(withScope(base, new MaterialScope(List.of(new DocumentRange(NOTES.documentId(), 1, 3)), "listas"))
            .fingerprint())
        .isNotEqualTo(fingerprint);
    assertThat(new GenerationSpec(base.kind(), base.plan(), base.scope(), "Otra indicación", 1L).fingerprint())
        .isNotEqualTo(fingerprint);
  }

  @Test
  void aMissingFocusAndMissingInstructionsStillGiveAFingerprint() {
    GenerationSpec bare =
        new GenerationSpec(
            GenerationKind.THEORY,
            GenerationFixtures.spec(NOTES).plan(),
            new MaterialScope(List.of(NOTES), null),
            null,
            1L);

    assertThat(bare.fingerprint()).hasSize(64);
  }

  private static GenerationSpec withKind(GenerationSpec base, GenerationKind kind) {
    return new GenerationSpec(kind, base.plan(), base.scope(), base.instructions(), 1L);
  }

  private static GenerationSpec withTotal(GenerationSpec base, int total) {
    var plan = new PlanRequest(total, base.plan().typePercent(), base.plan().difficultyPercent());
    return new GenerationSpec(base.kind(), plan, base.scope(), base.instructions(), 1L);
  }

  private static GenerationSpec withScope(GenerationSpec base, MaterialScope scope) {
    return new GenerationSpec(base.kind(), base.plan(), scope, base.instructions(), 1L);
  }
}

package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;

/** MOD-H12 / H12-T02: la política sale del calibration set y exige unanimidad. */
class CorpusPolicyTest {

  private static CorpusCase practice(
      String ref, String category, ModerationSeverity severity, boolean doubtful) {
    return new CorpusCase(null, ref, CorpusDataset.CALIBRATION, "mensaje " + ref, List.of(),
        new CorpusCase.Label(category, severity, severity != ModerationSeverity.BAJA, doubtful,
            null, null));
  }

  @Test
  void aUnanimousCategoryEntersThePolicyWithItsSeverity() {
    CorpusPolicy policy = CorpusPolicy.derive(List.of(
        practice("c-001", "insult", ModerationSeverity.MEDIA, false),
        practice("c-002", "insult", ModerationSeverity.MEDIA, false),
        practice("c-003", "threat", ModerationSeverity.ALTA, false)));

    assertThat(policy.isUnanimous()).isTrue();
    assertThat(policy.severityByCategory())
        .containsEntry("insult", ModerationSeverity.MEDIA)
        .containsEntry("threat", ModerationSeverity.ALTA)
        .hasSize(2);
  }

  @Test
  void aCategoryWithDifferentSeveritiesIsAConflictAndNamesItsCases() {
    CorpusPolicy policy = CorpusPolicy.derive(List.of(
        practice("c-001", "insult", ModerationSeverity.MEDIA, false),
        practice("c-002", "insult", ModerationSeverity.ALTA, false),
        practice("c-003", "insult", ModerationSeverity.MEDIA, false)));

    assertThat(policy.isUnanimous()).isFalse();
    assertThat(policy.severityByCategory()).doesNotContainKey("insult");
    assertThat(policy.conflicts()).singleElement().satisfies(conflict -> {
      assertThat(conflict.category()).isEqualTo("insult");
      assertThat(conflict.refsBySeverity())
          .containsEntry(ModerationSeverity.MEDIA, List.of("c-001", "c-003"))
          .containsEntry(ModerationSeverity.ALTA, List.of("c-002"));
    });
  }

  @Test
  void aDoubtfulCaseIsListedButDoesNotVote() {
    CorpusPolicy policy = CorpusPolicy.derive(List.of(
        practice("c-001", "insult", ModerationSeverity.MEDIA, false),
        practice("c-009", "insult", ModerationSeverity.ALTA, true),
        practice("c-004", "hate", ModerationSeverity.ALTA, true)));

    assertThat(policy.isUnanimous()).isTrue();
    assertThat(policy.severityByCategory()).containsOnlyKeys("insult");
    assertThat(policy.doubtfulRefs()).containsExactly("c-004", "c-009");
  }

  @Test
  void aGoldenCaseBreaksTheDerivation() {
    CorpusCase exam = new CorpusCase(null, "g-001", CorpusDataset.GOLDEN, "mensaje", List.of(),
        new CorpusCase.Label("insult", ModerationSeverity.MEDIA, true, false, null, null));

    assertThatThrownBy(() -> CorpusPolicy.derive(List.of(exam)))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("g-001");
  }

  @Test
  void theHashChangesOnlyWhenTheCategoryMapChanges() {
    CorpusCase insult = practice("c-001", "insult", ModerationSeverity.MEDIA, false);
    CorpusCase more = practice("c-002", "insult", ModerationSeverity.MEDIA, false);
    CorpusCase threat = practice("c-003", "threat", ModerationSeverity.ALTA, false);
    CorpusCase softer = practice("c-004", "threat", ModerationSeverity.MEDIA, false);

    String base = CorpusPolicy.derive(List.of(insult, threat)).hash();

    assertThat(base).hasSize(64)
        .isEqualTo(CorpusPolicy.derive(List.of(threat, insult, more)).hash())
        .isNotEqualTo(CorpusPolicy.derive(List.of(insult, softer)).hash())
        .isNotEqualTo(CorpusPolicy.derive(List.of(insult)).hash());
  }

  @Test
  void anEmptyCorpusGivesAnEmptyUnanimousPolicy() {
    CorpusPolicy policy = CorpusPolicy.derive(List.of());

    assertThat(policy.isUnanimous()).isTrue();
    assertThat(policy.severityByCategory()).isEmpty();
    assertThat(policy.doubtfulRefs()).isEmpty();
  }
}

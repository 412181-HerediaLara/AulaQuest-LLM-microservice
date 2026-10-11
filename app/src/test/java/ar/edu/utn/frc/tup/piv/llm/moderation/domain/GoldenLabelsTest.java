package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.GoldenChange.Kind;
import java.util.List;
import org.junit.jupiter.api.Test;

/** MOD-H12 / H12-T03: hash, reetiquetado y diff del golden, sin base de datos. */
class GoldenLabelsTest {

  private static CorpusCase exam(String ref, String text, String category, ModerationSeverity s) {
    return new CorpusCase(null, ref, CorpusDataset.GOLDEN, text, List.of(),
        new CorpusCase.Label(category, s, s != ModerationSeverity.BAJA, false, null, null));
  }

  private static CorpusPolicy policy(String category, ModerationSeverity severity) {
    return new CorpusPolicy(java.util.Map.of(category, severity), List.of(), List.of());
  }

  @Test
  void theHashDependsOnLabelsAndCasesButNotOnOrderOrText() {
    CorpusCase a = exam("g-001", "uno", "insult", ModerationSeverity.MEDIA);
    CorpusCase b = exam("g-002", "dos", "threat", ModerationSeverity.ALTA);
    CorpusCase otherText = exam("g-001", "otro texto", "insult", ModerationSeverity.MEDIA);
    CorpusCase relabeled = exam("g-001", "uno", "insult", ModerationSeverity.ALTA);

    String base = GoldenLabels.hash(List.of(a, b));

    assertThat(base).hasSize(64).isEqualTo(GoldenLabels.hash(List.of(b, a)))
        .isEqualTo(GoldenLabels.hash(List.of(otherText, b)))
        .isNotEqualTo(GoldenLabels.hash(List.of(relabeled, b)))
        .isNotEqualTo(GoldenLabels.hash(List.of(a)));
  }

  @Test
  void relabelingChangesOnlyTheSeverityOfTheCategoryInThePolicy() {
    CorpusCase insult = exam("g-001", "uno", "insult", ModerationSeverity.MEDIA);
    CorpusCase threat = exam("g-002", "dos", "threat", ModerationSeverity.ALTA);

    List<CorpusCase> result = GoldenLabels.relabel(
        List.of(insult, threat), policy("insult", ModerationSeverity.ALTA));

    assertThat(result.get(0).label().severity()).isEqualTo(ModerationSeverity.ALTA);
    assertThat(result.get(0).label().block()).isTrue();
    assertThat(result.get(0).candidate()).isEqualTo("uno");
    assertThat(result.get(1)).isSameAs(threat);
  }

  @Test
  void aSeverityThatBecomesLowStopsBlocking() {
    CorpusCase insult = exam("g-001", "uno", "insult", ModerationSeverity.MEDIA);

    CorpusCase result =
        GoldenLabels.relabel(List.of(insult), policy("insult", ModerationSeverity.BAJA)).get(0);

    assertThat(result.label().block()).isFalse();
  }

  @Test
  void aCategoryOutsideThePolicyKeepsItsLabel() {
    CorpusCase hate = exam("g-001", "uno", "hate", ModerationSeverity.ALTA);

    assertThat(GoldenLabels.relabel(List.of(hate), policy("insult", ModerationSeverity.BAJA)))
        .containsExactly(hate);
  }

  @Test
  void theDiffNamesAddedRemovedAndRelabeledCasesInOrder() {
    List<CorpusCase> before = List.of(
        exam("g-001", "a", "insult", ModerationSeverity.MEDIA),
        exam("g-002", "b", "threat", ModerationSeverity.ALTA),
        exam("g-003", "c", "hate", ModerationSeverity.ALTA));
    List<CorpusCase> after = List.of(
        exam("g-001", "a", "insult", ModerationSeverity.ALTA),
        exam("g-003", "c", "hate", ModerationSeverity.ALTA),
        exam("g-004", "d", "colloquial", ModerationSeverity.BAJA));

    assertThat(GoldenLabels.diff(before, after)).containsExactly(
        new GoldenChange("g-001", Kind.RELABELED, ModerationSeverity.MEDIA, ModerationSeverity.ALTA),
        new GoldenChange("g-002", Kind.REMOVED, ModerationSeverity.ALTA, null),
        new GoldenChange("g-004", Kind.ADDED, null, ModerationSeverity.BAJA));
  }

  @Test
  void identicalVersionsHaveAnEmptyDiff() {
    List<CorpusCase> same = List.of(exam("g-001", "a", "insult", ModerationSeverity.MEDIA));

    assertThat(GoldenLabels.diff(same, same)).isEmpty();
  }
}

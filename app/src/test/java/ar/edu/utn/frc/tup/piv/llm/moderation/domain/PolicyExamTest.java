package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** MOD-H10b: el examen reproduce al proveedor con la política de la versión y mide lo que acierta. */
class PolicyExamTest {

  private static final String OMNI = "omni-moderation";
  private static final ExamResult.Pairing PAIRING = new ExamResult.Pairing("a".repeat(64), 1);

  private static CorpusCase golden(String ref, ModerationSeverity severity) {
    return new CorpusCase(null, ref, CorpusDataset.GOLDEN, "texto " + ref, List.of(),
        new CorpusCase.Label("insult", severity, severity != ModerationSeverity.BAJA, false, null,
            null));
  }

  private static ClassificationResult score(double value) {
    return new ClassificationResult(value, true, "OFFENSIVE", OMNI);
  }

  private static SeverityClassifier policy(double media, double alta) {
    return new SeverityClassifier(Map.of(OMNI, new SeverityThresholds(media, alta)));
  }

  @Test
  void countsWhatBlocksWhatIsMissedAndWhatIsAFalsePositive() {
    List<CorpusCase> cases = List.of(
        golden("g-1", ModerationSeverity.ALTA),
        golden("g-2", ModerationSeverity.MEDIA),
        golden("g-3", ModerationSeverity.MEDIA),
        golden("g-4", ModerationSeverity.BAJA),
        golden("g-5", ModerationSeverity.BAJA));
    Map<String, ClassificationResult> answers = Map.of(
        "g-1", score(0.95), "g-2", score(0.90), "g-3", score(0.40),
        "g-4", score(0.88), "g-5", ClassificationResult.allow(OMNI));

    ExamResult exam = PolicyExam.run(policy(0.86, 0.92), OMNI, PAIRING, cases, answers);

    assertThat(exam.tally()).isEqualTo(new ExamResult.Tally(5, 3, 2, 2));
    assertThat(exam.failures().falsePositives()).containsExactly("g-4");
    assertThat(exam.failures().missedBlocks()).containsExactly("g-3");
    assertThat(exam.provider()).isEqualTo(OMNI);
    assertThat(exam.pairing()).isEqualTo(PAIRING);
    assertThat(exam.meetsTarget()).isFalse();
  }

  @Test
  void aNewPolicyChangesTheResultOverTheSameAnswers() {
    List<CorpusCase> cases = List.of(golden("g-1", ModerationSeverity.MEDIA));
    Map<String, ClassificationResult> answers = Map.of("g-1", score(0.40));

    assertThat(PolicyExam.run(policy(0.86, 0.92), OMNI, PAIRING, cases, answers).tally().blocked())
        .isZero();
    assertThat(PolicyExam.run(policy(0.30, 0.92), OMNI, PAIRING, cases, answers).tally().blocked())
        .isEqualTo(1);
  }

  @Test
  void anExamWithoutAnAnswerForACaseIsRefused() {
    assertThatThrownBy(() -> PolicyExam.run(policy(0.5, 0.9), OMNI, PAIRING,
        List.of(golden("g-1", ModerationSeverity.MEDIA)), Map.of()))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void theTargetIsNinetyPercentOfWhatMustBlockAndNoFalsePositive() {
    assertThat(exam(10, 9, List.of()).meetsTarget()).isTrue();
    assertThat(exam(10, 8, List.of()).meetsTarget()).isFalse();
    assertThat(exam(10, 10, List.of("g-9")).meetsTarget()).isFalse();
    assertThat(exam(0, 0, List.of()).meetsTarget()).isTrue();
  }

  private static ExamResult exam(int blocking, int blocked, List<String> falsePositives) {
    return new ExamResult(PAIRING, OMNI, new ExamResult.Tally(blocking, blocking, blocked, 0),
        new ExamResult.Failures(falsePositives, List.of()), null);
  }

  @Test
  void aVersionDiffNamesWhatChangedAgainstTheActiveOne() {
    PolicyRecord active = record(0.86, 0.92, "MEDIA", Map.of("INSULT", ModerationSeverity.MEDIA));
    PolicyRecord target = record(0.80, 0.92, "ALTA", Map.of("INSULT", ModerationSeverity.ALTA,
        "THREAT", ModerationSeverity.ALTA));

    List<PolicyDiff.Change> changes = PolicyDiff.between(target, Optional.of(active));

    assertThat(changes).containsExactly(
        new PolicyDiff.Change(PolicyDiff.Kind.THRESHOLD, OMNI + ".media", "0.86", "0.8"),
        new PolicyDiff.Change(PolicyDiff.Kind.PROVIDER_CATEGORY, "llama-guard.INSULT", "MEDIUM",
            "HIGH"),
        new PolicyDiff.Change(PolicyDiff.Kind.PROVIDER_CATEGORY, "llama-guard.THREAT", null, "HIGH"),
        new PolicyDiff.Change(PolicyDiff.Kind.CORPUS_CATEGORY, "insult", "MEDIUM", "HIGH"));
    assertThat(PolicyDiff.between(target, Optional.of(target))).isEmpty();
    assertThat(PolicyDiff.between(target, Optional.empty())).isEmpty();
  }

  private static PolicyRecord record(
      double media, double alta, String corpusSeverity,
      Map<String, ModerationSeverity> guard) {
    return new PolicyRecord(
        new PolicyVersion(1, Map.of(OMNI, new SeverityThresholds(media, alta)),
            Map.of("llama-guard", guard)),
        new PolicyRecord.Corpus("b".repeat(64),
            Map.of("insult", ModerationSeverity.valueOf(corpusSeverity)),
            Map.of("insult", "INSULT"), 1),
        new PolicyRecord.Origin(null, "motivo", UUID.randomUUID()), null);
  }
}

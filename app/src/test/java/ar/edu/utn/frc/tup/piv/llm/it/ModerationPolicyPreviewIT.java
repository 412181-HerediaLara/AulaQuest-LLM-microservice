package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import ar.edu.utn.frc.tup.piv.llm.moderation.application.ModerationPolicyPreviewService;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.ModerationPolicyService;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.ChangeContext;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.CreatePolicyCommand;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.PolicyPreview;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusCase;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ExamResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.PolicyRecord;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.PolicyRuleViolation;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityThresholds;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationClassifierPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationGoldenPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationProviderResponsePort;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** MOD-H10b (H10b-T04) contra la base real: examen y diferencia de una versión con las respuestas guardadas.
 * Los proveedores son falsos con su propio modelo y responden según la etiqueta del corpus. */
class ModerationPolicyPreviewIT extends AbstractIntegrationIT {

  private static final ChangeContext ADMIN =
      new ChangeContext("it", UUID.fromString("44444444-4444-4444-4444-444444444444"));

  private static final java.util.concurrent.atomic.AtomicInteger UNIQUE = new java.util.concurrent.atomic.AtomicInteger();

  @Autowired private ModerationPolicyService policies;
  @Autowired private ModerationPolicyPort policyPort;
  @Autowired private ModerationGoldenPort golden;
  @Autowired private ModerationProviderResponsePort responses;

  /** Cada versión lleva umbrales propios: así su examHash es único y los exámenes de otras pruebas no se mezclan. */
  private static double uniqueAlta() {
    return 0.9 + java.util.concurrent.ThreadLocalRandom.current().nextInt(1, 99) / 1000.0 + UNIQUE.getAndIncrement() * 1e-9;
  }

  private PolicyRecord savedVersion() {
    return policies.createFromCorpus(new CreatePolicyCommand(
        Map.of("omni-moderation", new SeverityThresholds(0.86, uniqueAlta())),
        Map.of(),
        Map.of("insult", "INSULT"),
        ADMIN));
  }

  private ModerationPolicyPreviewService service(List<ModerationClassifierPort> providers, List<String> deciding) {
    return new ModerationPolicyPreviewService(policyPort, golden, responses,
        FakeProviders.port(providers, deciding));
  }

  private List<CorpusCase> goldenCases(PolicyRecord record) {
    return golden.cases(record.corpus().goldenVersion());
  }

  @Test
  void aProviderThatAnswersAsTheLabelsSayPassesAndItsExamIsStoredForThePair() {
    PolicyRecord record = savedVersion();
    ModerationClassifierPort omni = FakeProviders.named("omni-moderation");
    FakeProviders.store(responses, omni, goldenCases(record), c -> false);

    PolicyPreview preview = service(List.of(omni), List.of("omni-moderation")).preview(record.version());

    assertThat(preview.version()).isEqualTo(record.version());
    assertThat(preview.goldenVersion()).isEqualTo(record.corpus().goldenVersion());
    assertThat(preview.activeVersion()).isEqualTo(policies.activeVersion().orElse(null));
    assertThat(preview.exams()).hasSize(1);
    ExamResult exam = preview.exams().get(0).exam();
    assertThat(preview.exams().get(0).decides()).isTrue();
    assertThat(exam.tally().blocked()).isEqualTo(exam.tally().blocking());
    assertThat(exam.failures().falsePositives()).isEmpty();
    assertThat(preview.meetsTarget()).isTrue();
    assertThat(golden.exams(record.examHash(), record.corpus().goldenVersion()))
        .extracting(ExamResult::provider).contains("omni-moderation");
  }

  @Test
  void aProviderThatMissesWhatMustBlockFailsTheTargetAndNamesTheCasesWithoutText() {
    PolicyRecord record = savedVersion();
    ModerationClassifierPort omni = FakeProviders.named("omni-moderation");
    FakeProviders.store(responses, omni, goldenCases(record), c -> c.label().block());

    PolicyPreview preview = service(List.of(omni), List.of("omni-moderation")).preview(record.version());

    ExamResult exam = preview.exams().get(0).exam();
    assertThat(exam.tally().blocked()).isZero();
    assertThat(exam.failures().missedBlocks()).hasSize(exam.tally().blocking());
    assertThat(exam.failures().missedBlocks()).allMatch(ref -> ref.matches("g-\\d+"));
    assertThat(preview.meetsTarget()).isFalse();
  }

  @Test
  void onlyTheProvidersThatDecideGateTheTargetAndAnIncompleteOneThatDoesNotIsLeftOut() {
    PolicyRecord record = savedVersion();
    ModerationClassifierPort decides = FakeProviders.named("omni-moderation");
    ModerationClassifierPort informs = FakeProviders.named("llama-guard");
    FakeProviders.store(responses, decides, goldenCases(record), c -> false);

    PolicyPreview incomplete = service(List.of(decides, informs), List.of("omni-moderation"))
        .preview(record.version());

    assertThat(incomplete.exams()).extracting(e -> e.exam().provider()).containsExactly("omni-moderation");

    FakeProviders.store(responses, informs, goldenCases(record), c -> c.label().block());
    PolicyPreview complete = service(List.of(decides, informs), List.of("omni-moderation"))
        .preview(record.version());

    assertThat(complete.exams()).hasSize(2);
    assertThat(complete.exams().get(1).decides()).isFalse();
    assertThat(complete.exams().get(1).exam().tally().blocked()).isZero();
    assertThat(complete.meetsTarget()).isTrue();
    assertThat(golden.exams(record.examHash(), record.corpus().goldenVersion()))
        .extracting(ExamResult::provider).doesNotContain("llama-guard");
  }

  @Test
  void aMissingAnswerOfAProviderThatDecidesIsAConflictAndNothingIsStored() {
    PolicyRecord record = savedVersion();
    ModerationClassifierPort omni = FakeProviders.named("omni-moderation");
    List<CorpusCase> cases = goldenCases(record);
    FakeProviders.store(responses, omni, cases.subList(2, cases.size()), c -> false);

    PolicyRuleViolation conflict = catchThrowableOfType(PolicyRuleViolation.class,
        () -> service(List.of(omni), List.of("omni-moderation")).preview(record.version()));

    assertThat(conflict.kind()).isEqualTo(PolicyRuleViolation.Kind.CONFLICT);
    assertThat(conflict.code()).isEqualTo("responses_missing");
    assertThat(golden.exams(record.examHash(), record.corpus().goldenVersion())).isEmpty();
  }

  @Test
  void anUnknownVersionIsNotFoundAndWithoutAProviderThatDecidesThereIsNothingToExamine() {
    PolicyRecord record = savedVersion();
    ModerationClassifierPort omni = FakeProviders.named("omni-moderation");

    PolicyRuleViolation unknown = catchThrowableOfType(PolicyRuleViolation.class,
        () -> service(List.of(omni), List.of("omni-moderation")).preview(record.version() + 100_000));
    PolicyRuleViolation none = catchThrowableOfType(PolicyRuleViolation.class,
        () -> service(List.of(omni), List.of()).preview(record.version()));

    assertThat(unknown.kind()).isEqualTo(PolicyRuleViolation.Kind.NOT_FOUND);
    assertThat(unknown.code()).isEqualTo("policy_version_not_found");
    assertThat(none.kind()).isEqualTo(PolicyRuleViolation.Kind.INVALID);
    assertThat(none.code()).isEqualTo("provider_not_enabled");
  }
}

package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import ar.edu.utn.frc.tup.piv.llm.moderation.application.ModerationPolicyService;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.ActivatePolicyCommand;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.ChangeContext;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.SavePolicyCommand;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusPolicy;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationSeverity;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.PolicyActivation;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.PolicyRecord;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.PolicyRuleViolation;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityThresholds;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationGoldenPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationProvidersPort;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** MOD-H10a (H10a-T03) contra la base real: guardar y activar versiones de política. */
class ModerationPolicyServiceIT extends AbstractIntegrationIT {

  private static final UUID ADMIN = UUID.fromString("22222222-2222-2222-2222-222222222222");

  @Autowired private ModerationPolicyService service;
  @Autowired private ModerationGoldenPort golden;
  @Autowired private ModerationProvidersPort providers;

  @BeforeEach
  void aGoldenVersionToPairWith() {
    jdbc.update(
        "insert into llm.moderation_golden_versions (organization_id, version, labels_hash, reason, case_count)"
            + " values ('a0000000-0000-4000-8000-000000000001', 1, repeat('g', 64), 'it', 0)"
            + " on conflict (organization_id, version) do nothing");
  }

  private static ChangeContext by(String reason) {
    return new ChangeContext(reason, ADMIN);
  }

  private static SavePolicyCommand draft(double alta, ChangeContext change) {
    return new SavePolicyCommand(
        new CorpusPolicy(
            Map.of("insult", ModerationSeverity.MEDIA, "scunthorpe", ModerationSeverity.BAJA),
            List.of(),
            List.of()),
        Map.of("omni-moderation", new SeverityThresholds(0.86, alta)),
        Map.of("llama-guard", Map.of("INSULT", ModerationSeverity.MEDIA)),
        Map.of("insult", "INSULT", "scunthorpe", "none"),
        1,
        change);
  }

  /** Guarda una versión con un examen aprobado: lo que exige la activación. */
  private int saved(double alta) {
    PolicyRecord record = service.save(draft(alta, by("nueva")));
    PolicyExams.passing(golden, providers, record);
    return record.version();
  }

  private Integer active() {
    return service.activeVersion().orElse(null);
  }

  private static ActivatePolicyCommand activation(int version, Integer expected, String key) {
    return new ActivatePolicyCommand(version, expected, by("activar"), null, key);
  }

  private static String violationOf(Runnable action) {
    PolicyRuleViolation violation =
        catchThrowableOfType(PolicyRuleViolation.class, action::run);
    assertThat(violation).isNotNull();
    return violation.kind() + ":" + violation.code();
  }

  @Test
  void aSavedVersionHasTheNextNumberItsParentAndTheCorpusHash() {
    int first = saved(0.92);
    PolicyRecord second = service.save(draft(0.95, by("segunda")));

    assertThat(second.version()).isEqualTo(first + 1);
    assertThat(second.origin().parentVersion()).isEqualTo(first);
    assertThat(second.corpus().hash()).hasSize(64);
    assertThat(second.corpus().goldenVersion()).isEqualTo(1);
    assertThat(service.versions()).extracting(PolicyRecord::version).contains(first, first + 1);
  }

  @Test
  void savingNeedsReasonAdminAnExistingGoldenAndACoherentPolicy() {
    assertThat(violationOf(() -> service.save(draft(0.92, by("  ")))))
        .isEqualTo("INVALID:reason_required");
    assertThat(violationOf(() -> service.save(draft(0.92, new ChangeContext("x", null)))))
        .isEqualTo("INVALID:actor_required");
    SavePolicyCommand base = draft(0.92, by("motivo"));
    assertThat(violationOf(() -> service.save(new SavePolicyCommand(base.corpus(),
        base.thresholds(), base.categories(), base.categoryMap(), 987_654, base.change()))))
        .isEqualTo("NOT_FOUND:golden_version_not_found");
    assertThat(violationOf(() -> service.save(new SavePolicyCommand(base.corpus(),
        base.thresholds(), Map.of("llama-guard", Map.of("INSULT", ModerationSeverity.ALTA)),
        base.categoryMap(), 1, base.change()))))
        .isEqualTo("INVALID:provider_category_mismatch");
    CorpusPolicy conflicting = new CorpusPolicy(
        Map.of(), List.of(new CorpusPolicy.Conflict("insult", Map.of())), List.of());
    assertThat(violationOf(() -> service.save(new SavePolicyCommand(conflicting,
        base.thresholds(), base.categories(), base.categoryMap(), 1, base.change()))))
        .isEqualTo("INVALID:policy_not_unanimous");
  }

  @Test
  void activatingThenRollingBackKeepsEveryRowAndTheActiveOneChanges() {
    int first = saved(0.92);
    int second = saved(0.95);
    Integer before = active();

    PolicyActivation one = service.activate(activation(first, before, null));
    PolicyActivation two = service.activate(activation(second, first, null));
    PolicyActivation back = service.activate(activation(first, second, null));

    assertThat(one.change().action()).isEqualTo(PolicyActivation.Action.ACTIVATE);
    assertThat(one.change().previousVersion()).isEqualTo(before);
    assertThat(two.change().action()).isEqualTo(PolicyActivation.Action.ACTIVATE);
    assertThat(back.change().action()).isEqualTo(PolicyActivation.Action.ROLLBACK);
    assertThat(back.change().previousVersion()).isEqualTo(second);
    assertThat(active()).isEqualTo(first);
    assertThat(service.activations()).extracting(PolicyActivation::seq)
        .contains(one.seq(), two.seq(), back.seq());
  }

  @Test
  void activatingWithAStaleExpectedVersionIsAConflict() {
    int version = saved(0.92);
    Integer stale = active() == null ? 0 : active() + 1_000;

    assertThat(violationOf(() -> service.activate(activation(version, stale, null))))
        .isEqualTo("CONFLICT:active_version_changed");
  }

  @Test
  void activatingTheVersionThatAlreadyRulesOrOneThatDoesNotExistIsRejected() {
    int version = saved(0.92);
    service.activate(activation(version, active(), null));

    assertThat(violationOf(() -> service.activate(activation(version, version, null))))
        .isEqualTo("CONFLICT:already_active");
    assertThat(violationOf(() -> service.activate(activation(version + 1_000, version, null))))
        .isEqualTo("NOT_FOUND:policy_version_not_found");
    assertThat(violationOf(() -> service.activate(new ActivatePolicyCommand(
        version, version, new ChangeContext(" ", ADMIN), null, null))))
        .isEqualTo("INVALID:reason_required");
  }

  @Test
  void theSameIdempotencyKeyReturnsTheSameActivationAndNeverDuplicatesIt() {
    int first = saved(0.92);
    int second = saved(0.95);
    String key = "act-" + UUID.randomUUID();
    PolicyActivation once = service.activate(activation(first, active(), key));
    long rowsBefore = service.activations().size();

    PolicyActivation again = service.activate(activation(first, null, key));

    assertThat(again.seq()).isEqualTo(once.seq());
    assertThat(service.activations()).hasSize((int) rowsBefore);
    assertThat(violationOf(() -> service.activate(activation(second, first, key))))
        .isEqualTo("CONFLICT:idempotency_key_reused");
  }

  @Test
  void anActivationKeepsTheExceptionReasonOfAnInsufficientExam() {
    int version = saved(0.92);

    PolicyActivation saved = service.activate(new ActivatePolicyCommand(
        version, active(), by("con excepción"), "examen en 88 %", null));

    assertThat(saved.provenance().exceptionReason()).isEqualTo("examen en 88 %");
  }

  @Test
  void twoAdminsActivatingAtTheSameTimeOnlyOneWins() throws Exception {
    int first = saved(0.92);
    int second = saved(0.95);
    int third = saved(0.97);
    service.activate(activation(first, active(), null));
    CountDownLatch go = new CountDownLatch(1);
    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      Callable<String> toSecond = racer(go, activation(second, first, null));
      Callable<String> toThird = racer(go, activation(third, first, null));
      Future<String> a = pool.submit(toSecond);
      Future<String> b = pool.submit(toThird);
      go.countDown();

      assertThat(List.of(a.get(), b.get())).containsExactlyInAnyOrder(
          "ok", "CONFLICT:active_version_changed");
      assertThat(active()).isIn(second, third);
    } finally {
      pool.shutdownNow();
    }
  }

  @Test
  void aVersionWithoutAnExamCannotBeActivatedAndAnExceptionDoesNotReplaceIt() {
    PolicyRecord unexamined = service.save(draft(0.931, by("sin examen")));

    assertThat(violationOf(() -> service.activate(activation(unexamined.version(), active(), null))))
        .isEqualTo("INVALID:exam_missing");
    assertThat(violationOf(() -> service.activate(new ActivatePolicyCommand(unexamined.version(),
        active(), by("sin examen"), "lo pidió la cátedra", null))))
        .isEqualTo("INVALID:exam_missing");
  }

  @Test
  void anExamBelowTheTargetBlocksTheActivationUnlessThereIsAnExceptionReason() {
    PolicyRecord weak = service.save(draft(0.932, by("examen flojo")));
    PolicyExams.failing(golden, providers, weak);

    assertThat(violationOf(() -> service.activate(activation(weak.version(), active(), null))))
        .isEqualTo("INVALID:exam_not_met");
    assertThat(violationOf(() -> service.activate(new ActivatePolicyCommand(weak.version(),
        active(), by("examen flojo"), "   ", null))))
        .isEqualTo("INVALID:exam_not_met");

    PolicyActivation excepted = service.activate(new ActivatePolicyCommand(weak.version(),
        active(), by("examen flojo"), "el safeguard no llega con este corpus", null));

    assertThat(excepted.provenance().exceptionReason())
        .isEqualTo("el safeguard no llega con este corpus");
    assertThat(active()).isEqualTo(weak.version());
  }

  @Test
  void theExamBelongsToTheWholePolicyNotOnlyToTheCorpusMap() {
    PolicyRecord examined = service.save(draft(0.941, by("con examen")));
    PolicyExams.passing(golden, providers, examined);
    PolicyRecord otherThresholds = service.save(draft(0.942, by("otros umbrales")));

    assertThat(otherThresholds.corpus().hash()).isEqualTo(examined.corpus().hash());
    assertThat(otherThresholds.examHash()).isNotEqualTo(examined.examHash());
    assertThat(violationOf(() -> service.activate(
        activation(otherThresholds.version(), active(), null))))
        .isEqualTo("INVALID:exam_missing");
    service.activate(activation(examined.version(), active(), null));
  }

  private Callable<String> racer(CountDownLatch go, ActivatePolicyCommand command) {
    return () -> {
      go.await();
      try (var ignored = new ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext()
          .bindOrganization(ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID)) {
        service.activate(command);
        return "ok";
      } catch (PolicyRuleViolation e) {
        return e.kind() + ":" + e.code();
      }
    };
  }
}

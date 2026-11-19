package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluationDoubtPort;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.PublishedEvaluationRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.DoubtTeamEvidence;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.EvaluationDoubt;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.EvaluationDoubtState;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** R1 del evaluador sostenible contra la base real: la duda se guarda una sola vez por intento,
 * se resuelve con un único ganador y el worker toma las vencidas sin pisarse (SKIP LOCKED). */
class EvaluationDoubtRepositoryIT extends AbstractIntegrationIT {
  private static final String SEEDED_RUBRIC = "10000000-0000-0000-0000-000000000002";
  private static final Instant NOW = Instant.parse("2026-11-18T10:00:00Z");

  @Autowired private EvaluationDoubtPort doubts;
  @Autowired private PublishedEvaluationRepository evaluations;
  @Autowired private PlatformTransactionManager transactionManager;

  private TransactionTemplate tx;

  @BeforeEach
  void createTransactionTemplate() {
    tx = new TransactionTemplate(transactionManager);
  }

  @Test
  void anOpenDoubtRoundTripsWithItsRepetitionsAndScope() {
    UUID challenge = UUID.randomUUID();
    UUID calibration = UUID.randomUUID();
    EvaluationDoubt doubt = open(NOW.plusSeconds(72_000), challenge, calibration);

    assertThat(doubts.insert(doubt)).isTrue();

    EvaluationDoubt read = doubts.findByAttempt(doubt.attemptId()).orElseThrow();
    assertThat(read).isEqualTo(doubt);
    assertThat(read.scope().challengeId()).isEqualTo(challenge);
    assertThat(read.scope().calibrationRunId()).isEqualTo(calibration);
    assertThat(read.repetitions()).hasSize(2);
    assertThat(read.repetitions().get(1).dimensions()).containsEntry("clarity", 85);
    assertThat(read.disagreeingDimensions()).containsExactly("clarity");
  }

  @Test
  void theTeamEvidenceRoundTripsPerDimensionAndADoubtWithoutItReadsNull() {
    var a = new DoubtTeamEvidence.Side("medium", 60, "dijo algo");
    var b = new DoubtTeamEvidence.Side("high", 85, "dijo todo");
    var team = new DoubtTeamEvidence(Map.of(
        "clarity", new DoubtTeamEvidence.Dimension(a, b,
            new DoubtTeamEvidence.Arbiter("CHOSEN", "rubric:clarity", "Eligió el lado B")),
        "autonomy", new DoubtTeamEvidence.Dimension(a, null, null)));
    EvaluationDoubt base = open(NOW.plusSeconds(72_000), null, null);
    EvaluationDoubt withTeam = new EvaluationDoubt(base.identity(), base.scope(),
        new EvaluationDoubt.Evidence(base.repetitions(), base.disagreeingDimensions(), team),
        base.timing(), base.state(), base.resolution());

    assertThat(doubts.insert(withTeam)).isTrue();

    EvaluationDoubt read = doubts.findByAttempt(withTeam.attemptId()).orElseThrow();
    assertThat(read.team()).isEqualTo(team);
    assertThat(jdbc.queryForObject("select team::text from llm.evaluation_doubts where attempt_id = ?",
        String.class, withTeam.attemptId())).contains("\"arbiter\"").contains("rubric:clarity");
    EvaluationDoubt plain = open(NOW.plusSeconds(72_000), null, null);
    doubts.insert(plain);
    assertThat(doubts.findByAttempt(plain.attemptId()).orElseThrow().team()).isNull();
    assertThat(jdbc.queryForObject("select team is null from llm.evaluation_doubts where attempt_id = ?",
        Boolean.class, plain.attemptId())).isTrue();
  }

  @Test
  void aSecondDoubtForTheSameAttemptOrEvaluationInsertsNothing() {
    EvaluationDoubt doubt = open(NOW.plusSeconds(60), null, null);
    assertThat(doubts.insert(doubt)).isTrue();
    assertThat(doubts.insert(doubt)).isFalse();
    assertThat(count(doubt.attemptId())).isEqualTo(1);
  }

  @Test
  void aDoubtOverAnEvaluationOfAnotherOrganizationOrNoneIsNotInserted() {
    EvaluationDoubt foreign = withScope(open(NOW, null, null),
        new EvaluationDoubt.Scope(UUID.randomUUID(), UUID.randomUUID(), null, null));
    assertThat(doubts.insert(foreign)).isFalse();

    UUID id = UUID.randomUUID();
    EvaluationDoubt orphan = EvaluationDoubt.underReview(
        new EvaluationDoubt.Identity(id, UUID.randomUUID()), scope(null, null), evidence(),
        new EvaluationDoubt.Timing(NOW, NOW));
    assertThat(doubts.insert(orphan)).isFalse();
  }

  @Test
  void aDoubtIsNotVisibleFromAnotherOrganization() {
    EvaluationDoubt doubt = open(NOW, null, null);
    doubts.insert(doubt);
    try (var other = organizationScope.bindOrganization(UUID.randomUUID())) {
      assertThat(doubts.findByAttempt(doubt.attemptId())).isEmpty();
    }
  }

  @Test
  void resolvingTransitionsOnceAndTheLoserGetsNothing() {
    EvaluationDoubt doubt = open(NOW.plusSeconds(60), null, null);
    doubts.insert(doubt);
    UUID teacher = UUID.randomUUID();
    UUID correction = insertCorrection(doubt);

    Optional<EvaluationDoubt> first = tx.execute(status -> doubts.resolve(
        doubts.lockByAttempt(doubt.attemptId()).orElseThrow(), EvaluationDoubtState.CORRECTED,
        new EvaluationDoubt.Resolution(NOW.plusSeconds(5), teacher, correction)));
    Optional<EvaluationDoubt> second = doubts.resolve(
        doubt, EvaluationDoubtState.AUTO_RELEASED,
        new EvaluationDoubt.Resolution(NOW.plusSeconds(9), null, null));

    assertThat(first).isPresent();
    assertThat(second).isEmpty();
    EvaluationDoubt read = doubts.findByAttempt(doubt.attemptId()).orElseThrow();
    assertThat(read.state()).isEqualTo(EvaluationDoubtState.CORRECTED);
    assertThat(read.resolution().resolvedBy()).isEqualTo(teacher);
    assertThat(read.resolution().correctionId()).isEqualTo(correction);
  }

  @Test
  void anInvalidTransitionIsRejectedByTheDomainBeforeTouchingTheRow() {
    EvaluationDoubt doubt = open(NOW, null, null);
    doubts.insert(doubt);
    EvaluationDoubt closed = doubts.resolve(
        doubt, EvaluationDoubtState.AUTO_RELEASED, new EvaluationDoubt.Resolution(NOW, null, null))
        .orElseThrow();
    assertThatThrownBy(() -> doubts.resolve(
            closed, EvaluationDoubtState.CONFIRMED,
            new EvaluationDoubt.Resolution(NOW, UUID.randomUUID(), null)))
        .isInstanceOf(RuntimeException.class)
        .hasMessageContaining("AUTO_RELEASED -> CONFIRMED");
    assertThat(doubts.findByAttempt(doubt.attemptId()).orElseThrow().state())
        .isEqualTo(EvaluationDoubtState.AUTO_RELEASED);
  }

  @Test
  void aNotHeldDoubtIsStoredResolvedAndIsNeverDue() {
    UUID attempt = published(UUID.randomUUID());
    EvaluationDoubt notHeld = EvaluationDoubt.notHeld(
        new EvaluationDoubt.Identity(attempt, evaluationOf(attempt)), scope(null, null), evidence(), NOW);
    assertThat(doubts.insert(notHeld)).isTrue();
    List<EvaluationDoubt> due = tx.execute(status -> doubts.lockDue(NOW.plusSeconds(999_999), 500));
    assertThat(due).extracting(EvaluationDoubt::attemptId).doesNotContain(attempt);
    assertThat(doubts.findByAttempt(attempt).orElseThrow().state()).isEqualTo(EvaluationDoubtState.NOT_HELD);
  }

  @Test
  void lockDueTakesOnlyOpenOverdueDoubtsOldestFirstAndHonoursTheLimit() {
    Instant base = Instant.parse("2031-01-01T00:00:00Z");
    EvaluationDoubt early = open(base, null, null);
    EvaluationDoubt later = open(base.plusSeconds(10), null, null);
    EvaluationDoubt future = open(base.plusSeconds(10_000), null, null);
    doubts.insert(later);
    doubts.insert(future);
    doubts.insert(early);

    List<UUID> taken = tx.execute(status ->
        doubts.lockDue(base.plusSeconds(100), 500).stream().map(EvaluationDoubt::attemptId).toList());
    assertThat(taken).contains(early.attemptId(), later.attemptId()).doesNotContain(future.attemptId());
    assertThat(taken.indexOf(early.attemptId())).isLessThan(taken.indexOf(later.attemptId()));

    List<UUID> limited = tx.execute(status ->
        doubts.lockDue(base.plusSeconds(100), 1).stream().map(EvaluationDoubt::attemptId).toList());
    assertThat(limited).hasSize(1);
  }

  @Test
  void dueAttemptIdsListsOnlyOpenOverdueOnesOldestFirstWithoutTheExcludedOnes() {
    Instant base = Instant.parse("2033-01-01T00:00:00Z");
    EvaluationDoubt early = open(base, null, null);
    EvaluationDoubt later = open(base.plusSeconds(10), null, null);
    EvaluationDoubt future = open(base.plusSeconds(10_000), null, null);
    doubts.insert(later);
    doubts.insert(future);
    doubts.insert(early);
    Instant cut = base.plusSeconds(100);

    List<UUID> all = doubts.dueAttemptIds(cut, List.of(), 5_000);
    List<UUID> withoutEarly = doubts.dueAttemptIds(cut, List.of(early.attemptId()), 5_000);
    List<UUID> limited = doubts.dueAttemptIds(cut, List.of(), 1);

    assertThat(all).contains(early.attemptId(), later.attemptId()).doesNotContain(future.attemptId());
    assertThat(all.indexOf(early.attemptId())).isLessThan(all.indexOf(later.attemptId()));
    assertThat(withoutEarly).contains(later.attemptId()).doesNotContain(early.attemptId());
    assertThat(limited).hasSize(1);
  }

  @Test
  void anExcludedOldestDoubtDoesNotHideTheNextOneEvenWithLimitOne() {
    Instant base = Instant.parse("2000-01-01T00:00:00Z");
    EvaluationDoubt oldest = open(base, null, null);
    EvaluationDoubt next = open(base.plusSeconds(1), null, null);
    doubts.insert(oldest);
    doubts.insert(next);
    List<UUID> everythingOlder = doubts.dueAttemptIds(base.plusSeconds(1), List.of(), 5_000);
    List<UUID> excluded = new java.util.ArrayList<>(everythingOlder);
    excluded.remove(next.attemptId());

    assertThat(doubts.dueAttemptIds(base.plusSeconds(1), excluded, 1)).containsExactly(next.attemptId());
  }

  @Test
  void lockDueByAttemptTakesOnlyThatDoubtWhileItIsOpenAndOverdue() {
    Instant base = Instant.parse("2034-01-01T00:00:00Z");
    EvaluationDoubt overdue = open(base, null, null);
    EvaluationDoubt future = open(base.plusSeconds(10_000), null, null);
    doubts.insert(overdue);
    doubts.insert(future);

    Optional<UUID> taken = tx.execute(status ->
        doubts.lockDueByAttempt(overdue.attemptId(), base.plusSeconds(1)).map(EvaluationDoubt::attemptId));
    Optional<UUID> notYet = tx.execute(status ->
        doubts.lockDueByAttempt(future.attemptId(), base.plusSeconds(1)).map(EvaluationDoubt::attemptId));
    Optional<UUID> unknown = tx.execute(status ->
        doubts.lockDueByAttempt(UUID.randomUUID(), base.plusSeconds(1)).map(EvaluationDoubt::attemptId));

    assertThat(taken).contains(overdue.attemptId());
    assertThat(notYet).isEmpty();
    assertThat(unknown).isEmpty();
  }

  @Test
  void lockDueByAttemptSkipsTheDoubtAnotherTransactionHoldsAndRequiresATransaction() throws Exception {
    Instant base = Instant.parse("2035-01-01T00:00:00Z");
    EvaluationDoubt only = open(base, null, null);
    doubts.insert(only);
    CountDownLatch locked = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    ExecutorService pool = Executors.newSingleThreadExecutor();
    try {
      var holder = pool.submit(() -> tx.execute(status -> {
        doubts.lockDueByAttempt(only.attemptId(), base.plusSeconds(1));
        locked.countDown();
        awaitQuietly(release);
        return true;
      }));
      assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
      Optional<EvaluationDoubt> other = tx.execute(status -> doubts.lockDueByAttempt(only.attemptId(), base.plusSeconds(1)));
      release.countDown();
      holder.get(10, TimeUnit.SECONDS);
      assertThat(other).isEmpty();
    } finally {
      release.countDown();
      pool.shutdownNow();
    }
    assertThatThrownBy(() -> doubts.lockDueByAttempt(only.attemptId(), NOW)).isInstanceOf(RuntimeException.class);
  }

  @Test
  void countDueBeforeCountsOnlyOpenDoubtsThatExpiredByThatInstant() {
    Instant base = Instant.parse("2036-01-01T00:00:00Z");
    long before = doubts.countDueBefore(base.plusSeconds(100));
    doubts.insert(open(base, null, null));
    doubts.insert(open(base.plusSeconds(10), null, null));
    doubts.insert(open(base.plusSeconds(10_000), null, null));

    assertThat(doubts.countDueBefore(base.plusSeconds(100))).isEqualTo(before + 2);
  }

  @Test
  void twoWorkersNeverTakeTheSameDueDoubt() throws Exception {
    Instant base = Instant.parse("2032-01-01T00:00:00Z");
    EvaluationDoubt only = open(base, null, null);
    doubts.insert(only);
    CountDownLatch locked = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    ExecutorService pool = Executors.newSingleThreadExecutor();
    try {
      var holder = pool.submit(() -> tx.execute(status -> {
        List<EvaluationDoubt> mine = doubts.lockDue(base.plusSeconds(1), 500);
        locked.countDown();
        awaitQuietly(release);
        return mine.stream().map(EvaluationDoubt::attemptId).toList();
      }));
      assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
      List<UUID> other = tx.execute(status ->
          doubts.lockDue(base.plusSeconds(1), 500).stream().map(EvaluationDoubt::attemptId).toList());
      release.countDown();
      assertThat(holder.get(10, TimeUnit.SECONDS)).contains(only.attemptId());
      assertThat(other).doesNotContain(only.attemptId());
    } finally {
      release.countDown();
      pool.shutdownNow();
    }
  }

  @Test
  void lockingRequiresAnOpenTransaction() {
    UUID attempt = UUID.randomUUID();
    assertThatThrownBy(() -> doubts.lockByAttempt(attempt)).isInstanceOf(RuntimeException.class);
    assertThatThrownBy(() -> doubts.lockDue(NOW, 1)).isInstanceOf(RuntimeException.class);
  }

  @Test
  void theDatabaseRejectsInconsistentStatesAndTooFewRepetitions() {
    EvaluationDoubt doubt = open(NOW, null, null);
    doubts.insert(doubt);
    assertThatThrownBy(() -> jdbc.update(
            "update llm.evaluation_doubts set state = 'CONFIRMED' where attempt_id = ?", doubt.attemptId()))
        .isInstanceOf(DataAccessException.class);
    assertThatThrownBy(() -> jdbc.update(
            "update llm.evaluation_doubts set state = 'BOGUS' where attempt_id = ?", doubt.attemptId()))
        .isInstanceOf(DataAccessException.class);
    assertThatThrownBy(() -> jdbc.update(
            "update llm.evaluation_doubts set repetitions = '[{}]'::jsonb where attempt_id = ?",
            doubt.attemptId()))
        .isInstanceOf(DataAccessException.class);
    assertThatThrownBy(() -> jdbc.update(
            "update llm.evaluation_doubts set state = 'AUTO_RELEASED', resolved_at = now(),"
                + " resolved_by = gen_random_uuid() where attempt_id = ?", doubt.attemptId()))
        .isInstanceOf(DataAccessException.class);
  }

  @Test
  void theOpenDoubtIndexIsPartialAndTheCalibrationColumnIsNullable() {
    assertThat(jdbc.queryForObject(
            "select indexdef from pg_indexes where schemaname = 'llm'"
                + " and indexname = 'evaluation_doubts_due_idx'", String.class))
        .contains("release_due_at").contains("UNDER_REVIEW");
    assertThat(jdbc.queryForObject(
            "select is_nullable from information_schema.columns where table_schema = 'llm'"
                + " and table_name = 'published_evaluations' and column_name = 'calibration_run_id'",
            String.class))
        .isEqualTo("YES");
  }

  @Test
  void publishingStoresTheCalibrationRunWhenGivenAndNullOtherwise() {
    UUID calibration = UUID.randomUUID();
    UUID withRun = appendEvaluation(calibration);
    UUID without = appendEvaluation(null);
    assertThat(jdbc.queryForObject(
            "select calibration_run_id from llm.published_evaluations where id = ?", UUID.class, withRun))
        .isEqualTo(calibration);
    assertThat(jdbc.queryForObject(
            "select calibration_run_id from llm.published_evaluations where id = ?", UUID.class, without))
        .isNull();
  }

  private UUID appendEvaluation(UUID calibrationRunId) {
    var row = new PublishedEvaluationRepository.EvaluationRow(
        UUID.randomUUID(),
        new PublishedEvaluationRepository.EvaluatedAttempt(
            UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "b".repeat(64)),
        new PublishedEvaluationRepository.EvaluationVersions(
            UUID.fromString(SEEDED_RUBRIC), "MODULAR_CUSTOM", "fake", "fake-evaluator-v1", "p-1", "pol-1"),
        80, NOW, List.of());
    return evaluations.append(row, null, calibrationRunId).orElseThrow();
  }

  private static void awaitQuietly(CountDownLatch latch) {
    try {
      latch.await(10, TimeUnit.SECONDS);
    } catch (InterruptedException exception) {
      Thread.currentThread().interrupt();
    }
  }

  private int count(UUID attempt) {
    return jdbc.queryForObject(
        "select count(*) from llm.evaluation_doubts where attempt_id = ?", Integer.class, attempt);
  }

  private EvaluationDoubt open(Instant due, UUID challenge, UUID calibration) {
    UUID attempt = published(UUID.randomUUID());
    return EvaluationDoubt.underReview(
        new EvaluationDoubt.Identity(attempt, evaluationOf(attempt)),
        scope(challenge, calibration), evidence(), new EvaluationDoubt.Timing(NOW, due));
  }

  private static EvaluationDoubt withScope(EvaluationDoubt doubt, EvaluationDoubt.Scope scope) {
    return new EvaluationDoubt(
        doubt.identity(), scope, doubt.evidence(), doubt.timing(), doubt.state(),
        doubt.resolution());
  }

  private static EvaluationDoubt.Scope scope(UUID challenge, UUID calibration) {
    return new EvaluationDoubt.Scope(TestOrganization.ID, UUID.randomUUID(), challenge, calibration);
  }

  private static EvaluationDoubt.Evidence evidence() {
    return new EvaluationDoubt.Evidence(
        List.of(
            new EvaluationDoubt.Repetition(40, Map.of("clarity", 30)),
            new EvaluationDoubt.Repetition(80, Map.of("clarity", 85))),
        List.of("clarity"));
  }

  private UUID evaluationOf(UUID attempt) {
    return jdbc.queryForObject(
        "select id from llm.published_evaluations where attempt_id = ?", UUID.class, attempt);
  }

  private UUID insertCorrection(EvaluationDoubt doubt) {
    UUID id = UUID.randomUUID();
    jdbc.update(
        "insert into llm.evaluation_corrections (id, evaluation_id, attempt_id, course_cohort_id,"
            + " teacher_id, origin, outcome, previous_score, new_score, previous_dimensions,"
            + " new_dimensions, reason) select ?, p.id, p.attempt_id, p.course_cohort_id, ?,"
            + " 'LOW_CONFIDENCE', 'CORRECTED', 80, 60, '[]'::jsonb, '[]'::jsonb, 'motivo'"
            + " from llm.published_evaluations p where p.id = ?",
        id, UUID.randomUUID(), doubt.evaluationId());
    return id;
  }

  private UUID published(UUID attempt) {
    jdbc.update(
        "INSERT INTO llm.published_evaluations (id, attempt_id, course_cohort_id, learner_id,"
            + " rubric_version_id, rubric_kind, provider, model_version_id, prompt_version,"
            + " policy_version, evaluated_content_hash, score, confidence, effective_prompt,"
            + " request_id, traceparent, organization_id)"
            + " VALUES (?, ?, ?, ?, ?::uuid, 'MODULAR_CUSTOM', 'fake', 'fake-evaluator-v1', 'p-1',"
            + " 'pol-1', ?, 80, 0.90, 'prompt', 'req-1', ?, 'a0000000-0000-4000-8000-000000000001'::uuid)",
        UUID.randomUUID(), attempt, UUID.randomUUID(), UUID.randomUUID(), SEEDED_RUBRIC,
        "a".repeat(64), "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01");
    return attempt;
  }
}

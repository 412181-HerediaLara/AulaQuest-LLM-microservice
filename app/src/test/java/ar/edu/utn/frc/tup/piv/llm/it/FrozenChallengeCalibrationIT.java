package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibratedRubricAdapter;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationRunRepository;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.in.SkillManagementUseCase;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibratedRubricPort.GoverningCalibration;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationActivationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationMigrationConfirmation;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluatorSkillDirectives;
import ar.edu.utn.frc.tup.piv.llm.application.skill.CalibrationSkillProfileSnapshotService;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Cómo se evalúa un desafío contra Postgres real (KD3, KD4 y la coherencia de
 * skills de KD5): la regla de la corrida que rige, el congelado en el primer
 * intento calificado, la recalibración del curso con desafíos congelados y no
 * congelados, y que rúbrica, instrucciones y skills salgan de la misma corrida. */
class FrozenChallengeCalibrationIT extends AbstractIntegrationIT {
  private static final String CHALLENGE_ROW =
      "select calibration_run_id, first_attempt_id, locked_at from"
          + " llm.challenge_calibration_assignments where challenge_id = ?";

  @Autowired private CalibratedRubricAdapter adapter;
  @Autowired private CalibrationRunRepository runs;
  @Autowired private CalibrationActivationService activation;
  @Autowired private CalibrationMigrationConfirmation confirmations;
  @Autowired private EvaluatorSkillDirectives directives;
  @Autowired private SkillManagementUseCase management;
  @Autowired private PlatformTransactionManager transactionManager;
  @Autowired private CalibrationSkillProfileSnapshotService snapshots;
  @Autowired private ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.JdbcCalibrationWorkflowStore store;

  @Test
  void aChallengeWithoutARowInheritsTheCourseActiveRun() {
    UUID course = UUID.randomUUID();
    Run courseRun = passedRun(course);
    activate(course, courseRun);

    assertThat(adapter.governingOf(UUID.randomUUID(), course))
        .contains(new GoverningCalibration(courseRun.rubric(), courseRun.id(), true));
  }

  @Test
  void anOwnRunThatIsStillPassedRulesTheChallenge() {
    UUID course = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();
    Run courseRun = passedRun(course);
    Run own = passedRun(course);
    activate(course, courseRun);
    assign(challenge, course, own.id(), false);

    assertThat(adapter.governingOf(challenge, course).orElseThrow().calibrationRunId())
        .isEqualTo(own.id());
  }

  @Test
  void anExpiredOwnRunThatWasNeverFrozenFallsBackToTheCourseRunNotTheInstitutionalOne() {
    UUID course = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();
    Run courseRun = passedRun(course);
    Run own = passedRun(course);
    activate(course, courseRun);
    assign(challenge, course, own.id(), false);
    runs.expire(own.id(), "NEW_RUBRIC_VERSION");

    assertThat(adapter.governingOf(challenge, course).orElseThrow().calibrationRunId())
        .isEqualTo(courseRun.id());
  }

  @Test
  void aFrozenRunKeepsRulingTheChallengeEvenAfterItExpires() {
    UUID course = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();
    Run courseRun = passedRun(course);
    Run own = passedRun(course);
    activate(course, courseRun);
    assign(challenge, course, own.id(), true);
    runs.expire(own.id(), "NEW_RUBRIC_VERSION");

    assertThat(adapter.governingOf(challenge, course).orElseThrow().calibrationRunId())
        .isEqualTo(own.id());
  }

  @Test
  void aCourseWithoutAnyCalibrationHasNothingThatRules() {
    assertThat(adapter.governingOf(UUID.randomUUID(), UUID.randomUUID())).isEmpty();
  }

  @Test
  void aChallengeThatInheritsIsCreatedFrozenOnTheRunThatEvaluatedIt() {
    UUID course = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();
    UUID attempt = UUID.randomUUID();
    Run courseRun = passedRun(course);
    activate(course, courseRun);

    assertThat(adapter.freezeOnFirstGradedAttempt(course, challenge, attempt, courseRun.id())).isTrue();

    var row = jdbc.queryForMap(CHALLENGE_ROW, challenge);
    assertThat(row.get("calibration_run_id")).isEqualTo(courseRun.id());
    assertThat(row.get("first_attempt_id")).isEqualTo(attempt);
    assertThat(row.get("locked_at")).isNotNull();
    assertThat(adapter.freezeOnFirstGradedAttempt(course, challenge, UUID.randomUUID(), courseRun.id()))
        .as("el segundo intento no vuelve a congelar")
        .isFalse();
    assertThat(jdbc.queryForMap(CHALLENGE_ROW, challenge).get("first_attempt_id")).isEqualTo(attempt);
  }

  @Test
  void freezingARowWhoseOwnRunExpiredPointsItAtTheRunThatReallyEvaluated() {
    UUID course = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();
    Run courseRun = passedRun(course);
    Run own = passedRun(course);
    activate(course, courseRun);
    assign(challenge, course, own.id(), false);
    runs.expire(own.id(), "NEW_RUBRIC_VERSION");
    UUID governing = adapter.governingOf(challenge, course).orElseThrow().calibrationRunId();

    assertThat(adapter.freezeOnFirstGradedAttempt(course, challenge, UUID.randomUUID(), governing)).isTrue();

    assertThat(jdbc.queryForMap(CHALLENGE_ROW, challenge).get("calibration_run_id"))
        .isEqualTo(courseRun.id());
    assertThat(adapter.governingOf(challenge, course).orElseThrow().calibrationRunId())
        .isEqualTo(courseRun.id());
  }

  @Test
  void aChallengeOfAnotherCourseIsNotFrozenByThisOne() {
    UUID course = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();
    Run courseRun = passedRun(course);
    assign(challenge, course, courseRun.id(), false);

    assertThat(adapter.freezeOnFirstGradedAttempt(UUID.randomUUID(), challenge, UUID.randomUUID(),
        courseRun.id())).isFalse();
    assertThat(jdbc.queryForMap(CHALLENGE_ROW, challenge).get("locked_at")).isNull();
  }

  @Test
  void twoConcurrentFirstAttemptsFreezeOnlyOnce() throws Exception {
    UUID course = UUID.randomUUID();
    Run courseRun = passedRun(course);
    activate(course, courseRun);
    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      for (int round = 0; round < 15; round++) {
        UUID challenge = UUID.randomUUID();
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Boolean>> results = new ArrayList<>();
        for (UUID attempt : List.of(first, second)) {
          results.add(pool.submit(() -> {
            start.await();
            return adapter.freezeOnFirstGradedAttempt(course, challenge, attempt, courseRun.id());
          }));
        }
        start.countDown();
        long froze = 0;
        for (Future<Boolean> result : results) {
          froze += Boolean.TRUE.equals(result.get()) ? 1 : 0;
        }

        assertThat(froze).as("ronda %d", round).isEqualTo(1);
        assertThat(jdbc.queryForObject(
            "select count(*) from llm.challenge_calibration_assignments where challenge_id = ?",
            Integer.class, challenge)).isEqualTo(1);
        assertThat(jdbc.queryForMap(CHALLENGE_ROW, challenge).get("first_attempt_id"))
            .isIn(first, second);
      }
    } finally {
      pool.shutdownNow();
    }
  }

  @Test
  void aFailedFreezeDoesNotAbortTheTransactionThatPublishesTheScore() {
    UUID course = UUID.randomUUID();
    UUID okChallenge = UUID.randomUUID();
    UUID brokenChallenge = UUID.randomUUID();
    Run courseRun = passedRun(course);
    var outer = new TransactionTemplate(transactionManager);

    outer.executeWithoutResult(status -> {
      assertThat(adapter.freezeOnFirstGradedAttempt(course, okChallenge, UUID.randomUUID(), courseRun.id()))
          .isTrue();
      // Una corrida inexistente rompe la FK: Postgres abortaría toda la
      // transacción si no fuera por el savepoint.
      assertThatThrownBy(() -> adapter.freezeOnFirstGradedAttempt(
          course, brokenChallenge, UUID.randomUUID(), UUID.randomUUID()))
          .isInstanceOf(DataAccessException.class);
      assertThat(jdbc.queryForObject("select 1", Integer.class)).isEqualTo(1);
    });

    assertThat(jdbc.queryForList(CHALLENGE_ROW, okChallenge)).hasSize(1);
    assertThat(jdbc.queryForList(CHALLENGE_ROW, brokenChallenge)).isEmpty();
  }

  @Test
  void recalibratingTheCourseMovesNeitherTheFrozenChallengesNorTheOnesNotSelected() {
    UUID course = UUID.randomUUID();
    Run first = passedRun(course);
    Run second = passedRun(course);
    activate(course, first);
    UUID frozen = UUID.randomUUID();
    UUID following = UUID.randomUUID();
    UUID notSelected = UUID.randomUUID();
    assign(frozen, course, first.id(), true);
    assign(following, course, first.id(), false);
    assign(notSelected, course, first.id(), false);

    var preview = new ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence
        .ChallengeCalibrationAssignmentRepository(jdbc).preview(course, second.id());
    assertThat(preview.locked()).containsExactly(frozen);
    assertThat(preview.migrable()).containsExactlyInAnyOrder(following, notSelected);

    Set<UUID> selected = Set.of(frozen, following);
    String token = confirmations.issue(course, second.id(), Set.of(frozen, following, notSelected));
    activation.activateAndMigrate(course, second.id(), actor(), token, selected);

    assertThat(rowRun(frozen)).as("congelado: no se mueve").isEqualTo(first.id());
    assertThat(rowRun(following)).as("no congelado y elegido: sigue al curso").isEqualTo(second.id());
    assertThat(rowRun(notSelected)).as("no elegido: queda donde estaba").isEqualTo(first.id());

    // Si la corrida vieja vence, el congelado se queda y el que quedó sin
    // mover cae a la activa del curso.
    runs.expire(first.id(), "NEW_RUBRIC_VERSION");
    assertThat(adapter.governingOf(frozen, course).orElseThrow().calibrationRunId()).isEqualTo(first.id());
    assertThat(adapter.governingOf(notSelected, course).orElseThrow().calibrationRunId())
        .isEqualTo(second.id());
    assertThat(adapter.governingOf(following, course).orElseThrow().calibrationRunId())
        .isEqualTo(second.id());
  }

  @Test
  void rubricTeacherPromptAndSkillsComeFromTheSameRun() {
    UUID course = UUID.randomUUID();
    ownCourse(course);
    UUID challenge = UUID.randomUUID();
    Run courseRun = passedRun(course);
    Run own = passedRun(course);
    withSkill(courseRun, course, "Instrucción del curso");
    withSkill(own, course, "Instrucción del desafío");
    jdbc.update("update llm.calibration_runs set teacher_prompt_calibrated = false where id = ?",
        courseRun.id());
    activate(course, courseRun);

    // Sin fila: todo del curso.
    assertThat(adapter.governingOf(challenge, course).orElseThrow())
        .isEqualTo(new GoverningCalibration(courseRun.rubric(), courseRun.id(), false));
    assertThat(directives.resolve(course, challenge).section())
        .contains("Instrucción del curso").doesNotContain("Instrucción del desafío");

    // Propia vigente: todo de la propia.
    assign(challenge, course, own.id(), false);
    assertThat(adapter.governingOf(challenge, course).orElseThrow())
        .isEqualTo(new GoverningCalibration(own.rubric(), own.id(), true));
    assertThat(directives.resolve(course, challenge).section())
        .contains("Instrucción del desafío").doesNotContain("Instrucción del curso");

    // Propia vencida y sin congelar: otra vez todo del curso (antes quedaba la
    // rúbrica institucional con las skills de la corrida vencida).
    runs.expire(own.id(), "NEW_RUBRIC_VERSION");
    assertThat(adapter.governingOf(challenge, course).orElseThrow().calibrationRunId())
        .isEqualTo(courseRun.id());
    assertThat(directives.resolve(course, challenge).section())
        .contains("Instrucción del curso").doesNotContain("Instrucción del desafío");

    // Congelada y vencida: todo de la congelada.
    jdbc.update("update llm.challenge_calibration_assignments set calibration_run_id = ?,"
        + " first_attempt_id = ?, locked_at = now() where challenge_id = ?",
        own.id(), UUID.randomUUID(), challenge);
    assertThat(adapter.governingOf(challenge, course).orElseThrow())
        .isEqualTo(new GoverningCalibration(own.rubric(), own.id(), true));
    assertThat(directives.resolve(course, challenge).section())
        .contains("Instrucción del desafío").doesNotContain("Instrucción del curso");
  }

  @Test
  void theCalibrationGateAcceptsAFrozenRunThatExpiredAndRejectsAnUnfrozenOne() {
    UUID course = UUID.randomUUID();
    Run courseRun = passedRun(course);
    Run old = passedRun(course);
    activate(course, courseRun);
    UUID frozen = UUID.randomUUID();
    UUID unfrozen = UUID.randomUUID();
    assign(frozen, course, old.id(), true);
    assign(unfrozen, course, old.id(), false);
    runs.expire(old.id(), "NEW_RUBRIC_VERSION");

    assertThat(store.hasValidCalibration(frozen)).isTrue();
    assertThat(store.hasValidCalibration(unfrozen)).isFalse();
  }

  private UUID rowRun(UUID challenge) {
    return (UUID) jdbc.queryForMap(CHALLENGE_ROW, challenge).get("calibration_run_id");
  }

  private static CallerIdentity actor() {
    return new CallerIdentity("admin-service", TEACHER, "req-" + UUID.randomUUID(),
        "trace-" + UUID.randomUUID());
  }

  private void withSkill(Run run, UUID course, String markdown) {
    var skill = management.create(new SkillManagementUseCase.CreateCommand(
        "kd-" + UUID.randomUUID().toString().substring(0, 8), "KD", "Skill de prueba",
        "PRIVATE", markdown, TEACHER, course));
    UUID snapshot = snapshots.capture(new CalibrationSkillProfileSnapshotService.CaptureCommand(
        run.id(), course, null, run.deployment(), run.rubric(), run.golden(),
        List.of(skill.skillVersionId()), "req-" + run.id(), "trace"));
    jdbc.update("update llm.calibration_runs set profile_snapshot_id = ? where id = ?", snapshot, run.id());
  }

  private void activate(UUID course, Run run) {
    jdbc.update(
        "insert into llm.active_calibrations (course_id, calibration_run_id,"
            + " activated_by_user_id) values (?,?,?) on conflict (course_id) do update set"
            + " calibration_run_id = excluded.calibration_run_id",
        course, run.id(), TEACHER);
  }

  private void assign(UUID challenge, UUID course, UUID run, boolean frozen) {
    jdbc.update(
        "insert into llm.challenge_calibration_assignments (challenge_id, course_id,"
            + " calibration_run_id, first_attempt_id, locked_at) values (?,?,?,?, "
            + (frozen ? "now()" : "null") + ")",
        challenge, course, run, frozen ? UUID.randomUUID() : null);
  }

  private Run passedRun(UUID course) {
    UUID rubric = rubricVersion(course);
    UUID golden = goldenSetVersion(course);
    UUID deployment = fakeDeployment("evaluator");
    UUID run = UUID.randomUUID();
    jdbc.update(
        "insert into llm.calibration_runs (id, course_id, rubric_version_id,"
            + " golden_set_version_id, model_deployment_id, state, reason, created_by_user_id,"
            + " finished_at) values (?,?,?,?,?,'PASSED','MANUAL', ?, now())",
        run, course, rubric, golden, deployment, TEACHER);
    return new Run(run, rubric, golden, deployment);
  }

  private UUID rubricVersion(UUID course) {
    UUID family = UUID.randomUUID();
    UUID version = UUID.randomUUID();
    jdbc.update(
        "insert into llm.rubric_families (id, scope, course_id, name, created_by_user_id, organization_id)"
            + " values (?, 'COURSE', ?, ?, ?, 'a0000000-0000-4000-8000-000000000001')",
        family, course, "RF-" + family, TEACHER);
    jdbc.update(
        "insert into llm.rubric_version_v2 (id, family_id, version_no, state, created_by_user_id,"
            + " published_at, name) values (?,?,1,'PUBLISHED',?, now(), ?)",
        version, family, TEACHER, "R-" + version);
    return version;
  }

  private UUID goldenSetVersion(UUID course) {
    UUID family = UUID.randomUUID();
    UUID version = UUID.randomUUID();
    jdbc.update(
        "insert into llm.golden_set_families (id, scope, course_id, name, created_by_user_id, organization_id)"
            + " values (?, 'COURSE', ?, ?, ?, 'a0000000-0000-4000-8000-000000000001')",
        family, course, "GF-" + family, TEACHER);
    jdbc.update(
        "insert into llm.golden_set_versions (id, family_id, version_no, state, created_by_user_id,"
            + " published_at) values (?,?,1,'PUBLISHED',?, now())",
        version, family, TEACHER);
    return version;
  }

  /** @param id corrida de calibración
   * @param rubric versión de rúbrica de la corrida
   * @param golden versión del golden set
   * @param deployment despliegue del modelo */
  private record Run(UUID id, UUID rubric, UUID golden, UUID deployment) { }
}

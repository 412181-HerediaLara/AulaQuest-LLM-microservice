package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.PublishedEvaluationRepository;
import ar.edu.utn.frc.tup.piv.llm.application.model.CorrectionOrigin;
import ar.edu.utn.frc.tup.piv.llm.application.model.CorrectionOutcome;
import ar.edu.utn.frc.tup.piv.llm.application.model.EvaluationCorrection;
import ar.edu.utn.frc.tup.piv.llm.application.model.ScoreSnapshot;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluationCorrectionPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationDriftMonitor;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** V3 contra la base real: la ventana sale de las correcciones guardadas, el aviso queda en el
 * outbox una sola vez por corrida y vuelve a salir si la distancia baja y sube de nuevo. */
class CalibrationDriftMonitorIT extends AbstractIntegrationIT {
  private static final String SEEDED_RUBRIC = "10000000-0000-0000-0000-000000000002";
  private static final String TYPE = "CALIBRATION_DRIFT_DETECTED";

  @Autowired private CalibrationDriftMonitor monitor;
  @Autowired private PublishedEvaluationRepository evaluations;
  @Autowired private PlatformTransactionManager transactionManager;
  @Autowired private ObjectMapper mapper;
  @Autowired private EvaluationCorrectionPort corrections;

  private final UUID course = UUID.randomUUID();

  @Test
  void warnsOncePerRunWithTheWindowTakenFromTheStoredCorrections() throws Exception {
    UUID run = UUID.randomUUID();
    EvaluationCorrection last = null;
    for (int i = 0; i < 9; i++) {
      last = correct(evaluation(run, 80), 70);
    }
    monitor.onCorrection(last);
    assertThat(outbox(run)).isEmpty();

    last = correct(evaluation(run, 80), 70);
    monitor.onCorrection(last);
    last = correct(evaluation(run, 80), 70);
    monitor.onCorrection(last);

    List<String> rows = outbox(run);
    assertThat(rows).hasSize(1);
    JsonNode payload = mapper.readTree(rows.get(0));
    assertThat(payload.get("course_id").asText()).isEqualTo(course.toString());
    assertThat(payload.get("window").get("sample_count").asInt()).isEqualTo(10);
    assertThat(payload.get("mean_final_distance").decimalValue()).isEqualByComparingTo(new BigDecimal("10"));
    assertThat(payload.get("dimensions").get("mean_distances").get("clarity").decimalValue())
        .isEqualByComparingTo(new BigDecimal("10"));
    assertThat(payload.get("sample_bias").asText()).contains("notas dudosas y apelaciones");
    assertThat(jdbc.queryForObject(
            "select alerted from llm.calibration_drift_state where calibration_run_id = ?", Boolean.class, run))
        .isTrue();
  }

  @Test
  void correctionsSavedThroughThePortTriggerTheMeasurementAfterCommit() throws Exception {
    UUID run = UUID.randomUUID();
    TransactionTemplate tx = new TransactionTemplate(transactionManager);
    for (int i = 0; i < 10; i++) {
      UUID evaluationId = evaluation(run, 80);
      EvaluationCorrection model = model(evaluationId, CorrectionOutcome.CORRECTED, 60);
      Optional<EvaluationCorrection> saved = tx.execute(status -> corrections.insert(model));
      assertThat(saved).isPresent();
    }

    assertThat(outbox(run)).hasSize(1);
    assertThat(jdbc.queryForObject(
            "select sample_count from llm.calibration_drift_state where calibration_run_id = ?", Integer.class, run))
        .isEqualTo(10);
  }

  @Test
  void anotherRunHasItsOwnWindowAndItsOwnWarning() throws Exception {
    UUID noisy = UUID.randomUUID();
    UUID calm = UUID.randomUUID();
    for (int i = 0; i < 10; i++) {
      monitor.onCorrection(correct(evaluation(noisy, 80), 60));
      monitor.onCorrection(correct(evaluation(calm, 80), 79));
    }

    assertThat(outbox(noisy)).hasSize(1);
    assertThat(outbox(calm)).isEmpty();
  }

  @Test
  void warnsAgainOnlyAfterTheMeanDroppedUnderTheLimit() throws Exception {
    UUID run = UUID.randomUUID();
    EvaluationCorrection last = null;
    for (int i = 0; i < 10; i++) {
      last = correct(evaluation(run, 80), 70);
    }
    monitor.onCorrection(last);
    assertThat(outbox(run)).hasSize(1);
    // 20 mantenidas desplazan de la ventana a las 10 corregidas: la media baja a 0 y rearma el aviso.
    for (int i = 0; i < 20; i++) {
      last = upheld(evaluation(run, 80));
      monitor.onCorrection(last);
    }
    assertThat(outbox(run)).hasSize(1);
    assertThat(jdbc.queryForObject(
            "select alerted from llm.calibration_drift_state where calibration_run_id = ?", Boolean.class, run))
        .isFalse();
    for (int i = 0; i < 20; i++) {
      last = correct(evaluation(run, 80), 60);
      monitor.onCorrection(last);
    }

    assertThat(outbox(run)).hasSize(2);
    assertThat(jdbc.queryForObject(
            "select emissions from llm.calibration_drift_state where calibration_run_id = ?", Integer.class, run))
        .isEqualTo(2);
  }

  @Test
  void anEvaluationWithoutACalibrationRunLeavesNoState() {
    EvaluationCorrection last = correct(evaluation(null, 80), 10);

    monitor.onCorrection(last);

    assertThat(jdbc.queryForObject("select count(*) from llm.calibration_drift_state where course_cohort_id = ?",
        Integer.class, course)).isZero();
  }

  private List<String> outbox(UUID run) {
    return jdbc.queryForList(
        "select payload::text from llm.event_outbox where event_type = ? and payload->>'calibration_run_id' = ?",
        String.class, TYPE, run.toString());
  }

  private UUID evaluation(UUID run, int score) {
    var dimension = new PublishedEvaluationRepository.DimensionRow(
        UUID.randomUUID(), "clarity", "Claridad", BigDecimal.ONE, 1, score);
    var row = new PublishedEvaluationRepository.EvaluationRow(
        UUID.randomUUID(),
        new PublishedEvaluationRepository.EvaluatedAttempt(UUID.randomUUID(), course, UUID.randomUUID(), "b".repeat(64)),
        new PublishedEvaluationRepository.EvaluationVersions(
            UUID.fromString(SEEDED_RUBRIC), "MODULAR_CUSTOM", "fake", "fake-evaluator-v1", "p-1", "pol-1"),
        score, Instant.now(), List.of(dimension));
    return evaluations.append(row, null, run).orElseThrow();
  }

  private EvaluationCorrection correct(UUID evaluationId, int teacherScore) {
    return record(evaluationId, CorrectionOutcome.CORRECTED, teacherScore);
  }

  private EvaluationCorrection upheld(UUID evaluationId) {
    return record(evaluationId, CorrectionOutcome.UPHELD, 80);
  }

  /** Guarda la corrección con SQL directo y devuelve el modelo que el monitor recibe. */
  private EvaluationCorrection record(UUID evaluationId, CorrectionOutcome outcome, int teacherScore) {
    UUID attempt = jdbc.queryForObject("select attempt_id from llm.published_evaluations where id = ?", UUID.class,
        evaluationId);
    int original = jdbc.queryForObject("select score from llm.published_evaluations where id = ?", Integer.class,
        evaluationId);
    String dimensions = "[{\"key\":\"clarity\",\"score\":" + teacherScore + "}]";
    String before = "[{\"key\":\"clarity\",\"score\":" + original + "}]";
    EvaluationCorrection model = model(evaluationId, outcome, teacherScore);
    UUID id = model.id();
    new TransactionTemplate(transactionManager).executeWithoutResult(status -> jdbc.update(
        "insert into llm.evaluation_corrections (id, evaluation_id, appeal_id, attempt_id, course_cohort_id,"
            + " teacher_id, origin, outcome, previous_score, new_score, previous_dimensions, new_dimensions,"
            + " reason, created_at) values (?, ?, null, ?, ?, ?, 'LOW_CONFIDENCE', ?, ?, ?, ?::jsonb, ?::jsonb,"
            + " 'motivo', clock_timestamp())",
        id, evaluationId, attempt, course, UUID.randomUUID(), outcome.name(), original, teacherScore, before,
        dimensions));
    return model;
  }

  private EvaluationCorrection model(UUID evaluationId, CorrectionOutcome outcome, int teacherScore) {
    UUID attempt = jdbc.queryForObject("select attempt_id from llm.published_evaluations where id = ?", UUID.class,
        evaluationId);
    UUID learner = jdbc.queryForObject("select learner_id from llm.published_evaluations where id = ?", UUID.class,
        evaluationId);
    int original = jdbc.queryForObject("select score from llm.published_evaluations where id = ?", Integer.class,
        evaluationId);
    return new EvaluationCorrection(
        UUID.randomUUID(),
        new EvaluationCorrection.Target(evaluationId, attempt, course, learner),
        new EvaluationCorrection.Decision(null, UUID.randomUUID(), CorrectionOrigin.LOW_CONFIDENCE, outcome, "motivo"),
        new ScoreSnapshot(original, Map.of("clarity", original)),
        new ScoreSnapshot(teacherScore, Map.of("clarity", teacherScore)),
        Instant.now());
  }
}

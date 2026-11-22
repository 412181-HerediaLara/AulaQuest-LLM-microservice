package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.parameter.StagedScoringProperties;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ClosedAttempt;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.EvaluationOutcome;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.fasterxml.jackson.databind.node.ArrayNode;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Un curso que fijó su evaluador en un candidato de calibración que después se
 * archivó sigue evaluando con ese modelo. Antes el ruteo lo elegía pero el
 * adapter lo buscaba filtrando los archivados, cortaba antes de despachar y la
 * evaluación del uso de IA se difería con MODEL_UNAVAILABLE hasta agotar los
 * reintentos (incidente del 2026-11-19). */
class ArchivedCourseEvaluatorIT extends AbstractIntegrationIT {

  /** Evaluador propio del curso; el global queda apagado para comprobar que rige la cadena del curso. */
  private static final UUID COURSE_EVALUATOR =
      UUID.nameUUIDFromBytes("it-archived-course-evaluator".getBytes(StandardCharsets.UTF_8));

  @Autowired private AttemptEvaluationService evaluation;
  @Autowired private StagedScoringProperties staged;

  @BeforeEach
  void cleanState() {
    purgeCallLog(null);
    jdbc.update("DELETE FROM llm.event_outbox");
    jdbc.update("DELETE FROM llm.deferred_evaluation_resumptions");
    jdbc.update("DELETE FROM llm.deferred_evaluation_failures");
    jdbc.update("DELETE FROM llm.deferred_evaluations");
    jdbc.update("DELETE FROM llm.evaluator_incidents");
    jdbc.update(
        "insert into llm.model_deployments (id, credential_id, provider_key, adapter_version, model_id,"
            + " model_version, capabilities, evaluator_state, state) values (?, ?, 'fake', '1',"
            + " 'fake-evaluator-v1', 'v1', '{}'::jsonb, 'CANDIDATE', 'ENABLED') on conflict (id) do update set"
            + " state = 'ENABLED', candidate_archived_at = null",
        COURSE_EVALUATOR,
        FAKE_CREDENTIAL);
  }

  @AfterEach
  void restore() {
    jdbc.update("DELETE FROM llm.course_function_model_config WHERE model_deployment_id = ?", COURSE_EVALUATOR);
    seedFakeFunctionAssignment("evaluator", "fake-evaluator-v1");
  }

  @Test
  void aCourseEvaluatorArchivedAsCalibrationCandidateStillEvaluatesTheAttempt() {
    ClosedAttempt attempt = attempt();
    jdbc.update(
        "insert into llm.course_function_model_config (course_cohort_id, function, model_deployment_id,"
            + " enabled, activation_state, organization_id) values (?, 'evaluator', ?, true, 'ACTIVE', ?)",
        attempt.courseCohortId(),
        COURSE_EVALUATOR,
        TestOrganization.ID);
    jdbc.update("update llm.model_deployments set candidate_archived_at = now() where id = ?", COURSE_EVALUATOR);
    // Sin evaluador global, solo el del curso puede responder.
    jdbc.update("UPDATE llm.function_model_config SET enabled = false WHERE function = 'evaluator'");

    assertThat(evaluation.evaluate(attempt)).isEqualTo(EvaluationOutcome.COMPLETED);

    // El evaluador de intentos puntúa con la regla escalonada: la primera tanda coincide y no hay más llamadas.
    assertThat(jdbc.queryForList("SELECT function_key FROM llm.ai_call_log", String.class))
        .hasSize(staged.initialCalls())
        .containsOnly("EVALUATOR");
    assertThat(jdbc.queryForObject(
        "SELECT count(*) FROM llm.published_evaluations WHERE attempt_id = ?", Integer.class, attempt.attemptId()))
        .isEqualTo(1);
    assertThat(jdbc.queryForObject("SELECT count(*) FROM llm.deferred_evaluations WHERE attempt_id = ?"
        + " AND state = 'DEFERRED'", Integer.class, attempt.attemptId())).isZero();
  }

  private ClosedAttempt attempt() {
    ArrayNode transcript = json.createArrayNode();
    transcript.addObject().put("role", "user").put("content", "probé la recursión antes de preguntar");
    UUID course = UUID.randomUUID();
    ownCourse(course);
    return new ClosedAttempt(UUID.randomUUID(), course, UUID.randomUUID(), UUID.randomUUID(), transcript);
  }
}

package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ClosedAttempt;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.EvaluationOutcome;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationOutcomeRecorder;
import ar.edu.utn.frc.tup.piv.llm.application.service.NoAiConfirmation;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.util.ReflectionTestUtils;

/** Un curso sin IA no recibe respuesta del evaluador, contra la base real: ni
 * evento en el outbox ni evaluación, y la fila del claim queda cerrada con la
 * transcripción purgada (D3). Sin dato de Cursos el intento espera. */
class CourseWithoutAiEvaluationIT extends AbstractIntegrationIT {
  @Autowired private AttemptEvaluationService evaluation;
  @Autowired private EvaluationOutcomeRecorder recorder;
  @Autowired private NoAiConfirmation noAiConfirmation;

  private final ObjectMapper mapper = new ObjectMapper();
  private final UUID course = UUID.randomUUID();

  @AfterEach
  void restoreTheRealClock() {
    ReflectionTestUtils.setField(noAiConfirmation, "clock", Clock.systemUTC());
  }

  private ClosedAttempt attempt(JsonNode transcript) {
    return new ClosedAttempt(UUID.randomUUID(), course, UUID.randomUUID(), UUID.randomUUID(), transcript);
  }

  private JsonNode chat() {
    var transcript = mapper.createArrayNode();
    transcript.addObject().put("role", "student").put("content", "no entiendo mi recursión");
    transcript.addObject().put("role", "tutor").put("content", "¿Qué probaste?");
    return transcript;
  }

  private int outboxRowsOf(UUID attemptId) {
    Integer rows =
        jdbc.queryForObject(
            "SELECT count(*) FROM llm.event_outbox WHERE message_key = ?",
            Integer.class,
            attemptId.toString());
    return rows == null ? 0 : rows;
  }

  private Map<String, Object> queueRowOf(UUID attemptId) {
    return jdbc.queryForMap(
        "SELECT state, last_reason, transcript IS NULL AS purged FROM llm.deferred_evaluations"
            + " WHERE attempt_id = ?",
        attemptId);
  }

  @Test
  void aCourseWithoutAiPublishesNothingAndClosesItsRowWithTheTranscriptPurged() {
    when(modes.modeOf(course)).thenReturn(CourseAiMode.NO_AI);
    ClosedAttempt closed = attempt(chat());

    assertThat(evaluation.evaluate(closed)).isEqualTo(EvaluationOutcome.SKIPPED_NO_AI);

    assertThat(outboxRowsOf(closed.attemptId())).isZero();
    assertThat(queueRowOf(closed.attemptId()))
        .containsEntry("state", "COMPLETED")
        .containsEntry("purged", true);
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM llm.published_evaluations WHERE attempt_id = ?",
                Integer.class,
                closed.attemptId()))
        .isZero();
    // Una reentrega de ATTEMPT_CLOSED encuentra la fila cerrada y tampoco publica.
    assertThat(evaluation.evaluate(closed)).isEqualTo(EvaluationOutcome.COMPLETED);
    assertThat(outboxRowsOf(closed.attemptId())).isZero();
  }

  @Test
  void aCourseWithoutAiAndAnEmptyChatDoesNotPublishScoreNotEvaluated() {
    when(modes.modeOf(course)).thenReturn(CourseAiMode.NO_AI);
    ClosedAttempt closed = attempt(mapper.createArrayNode());

    assertThat(evaluation.evaluate(closed)).isEqualTo(EvaluationOutcome.SKIPPED_NO_AI);
    assertThat(outboxRowsOf(closed.attemptId())).isZero();
  }

  @Test
  void withoutDataTheAttemptWaitsAndIsClosedOnlyIfItStaysWithoutAiTheMinimumTime() {
    // El resto de los cursos estacionados sigue sin dato: esta pasada no los toca.
    when(modes.modeOf(any())).thenReturn(CourseAiMode.UNKNOWN);
    ClosedAttempt closed = attempt(chat());

    assertThat(evaluation.evaluate(closed)).isEqualTo(EvaluationOutcome.RULES_PENDING);
    assertThat(queueRowOf(closed.attemptId()))
        .containsEntry("state", "DEFERRED")
        .containsEntry("last_reason", "RULES_ENGINE_PENDING")
        .containsEntry("purged", false);

    when(modes.modeOf(course)).thenReturn(CourseAiMode.NO_AI);
    recorder.resumeRulesParked(10_000);
    // Ni la primera lectura sin IA ni otra enseguida purgan: tiene que sostenerse 10 min.
    recorder.resumeRulesParked(10_000);
    assertThat(queueRowOf(closed.attemptId())).containsEntry("purged", false);
    ReflectionTestUtils.setField(
        noAiConfirmation, "clock", Clock.offset(Clock.systemUTC(), Duration.ofMinutes(11)));
    recorder.resumeRulesParked(10_000);

    assertThat(queueRowOf(closed.attemptId()))
        .containsEntry("state", "COMPLETED")
        .containsEntry("purged", true);
    assertThat(outboxRowsOf(closed.attemptId())).isZero();
  }
}

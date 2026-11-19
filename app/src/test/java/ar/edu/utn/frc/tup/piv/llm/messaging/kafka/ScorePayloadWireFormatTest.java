package ar.edu.utn.frc.tup.piv.llm.messaging.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.model.ScoreCorrectedEvent;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.AttemptIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.EvaluatorInfo;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ScoreCalculated;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ScoreDeferred;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ScoreDetails;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ScoreNotEvaluated;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationOutcomeRecorder.EvaluatorRecovered;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationOutcomeRecorder.EvaluatorUnavailable;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationOutcomeRecorder.RetryExhausted;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricKind;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Guards the JSON wire names emitted by all SCORE and evaluator outbox payloads. */
class ScorePayloadWireFormatTest {

  /** El mismo serializador con el que el outbox escribe el payload. */
  private final ObjectMapper mapper = EventOutboxRepository.snakeCasePayloadMapper(new ObjectMapper());
  private final UUID attemptId = UUID.randomUUID();
  private final UUID courseCohortId = UUID.randomUUID();
  private final UUID learnerId = UUID.randomUUID();

  @Test
  void scorePayloadsUseSnakeCaseForEveryMultiWordField() throws Exception {
    assertFields(
        new ScoreCalculated(
            new AttemptIdentity(attemptId, courseCohortId, learnerId),
            new ScoreDetails(
                UUID.randomUUID(),
                RubricKind.DEFAULT_INSTITUTIONAL,
                80,
                Map.of("clarity", 80),
                Map.of("clarity", "correcta"),
                new EvaluatorInfo("fake", "fake-evaluator-v1"),
                false)),
        "attempt_id",
        "course_cohort_id",
        "learner_id",
        "rubric_version_id",
        "rubric_kind");
    assertFields(
        new ScoreDeferred(
            attemptId, courseCohortId, learnerId, "MODEL_UNAVAILABLE", "2026-10-12T00:00:00Z"),
        "attempt_id",
        "course_cohort_id",
        "learner_id",
        "retry_from");
    assertFields(
        new ScoreNotEvaluated(attemptId, courseCohortId, learnerId, "NO_CHAT"),
        "attempt_id",
        "course_cohort_id",
        "learner_id");
    assertFields(
        new ScoreCorrectedEvent(
            new ScoreCorrectedEvent.Identity(attemptId, courseCohortId, learnerId),
            new ScoreCorrectedEvent.Details(
                UUID.randomUUID(), UUID.randomUUID(), 60, 80, Map.of("clarity", 80), "APPEAL")),
        "attempt_id",
        "course_cohort_id",
        "learner_id",
        "correction_id",
        "rubric_version_id",
        "previous_score");
  }

  @Test
  void scoreUnderReviewCarriesTheContractFieldsInSnakeCaseWithAnExplicitNullChallenge() throws Exception {
    var withChallenge = new AttemptEvaluationService.ScoreUnderReview(
        attemptId, courseCohortId, learnerId, UUID.randomUUID(), "2026-11-19T20:00:00Z");
    assertFields(withChallenge, "attempt_id", "course_cohort_id", "learner_id", "challenge_id", "review_due_at");

    JsonNode body = mapper.readTree(mapper.writeValueAsString(new AttemptEvaluationService.ScoreUnderReview(
        attemptId, courseCohortId, learnerId, null, "2026-11-19T20:00:00Z")));
    assertThat(body.has("challenge_id")).isTrue();
    assertThat(body.get("challenge_id").isNull()).isTrue();
    assertThat(body.get("review_due_at").asText()).isEqualTo("2026-11-19T20:00:00Z");
    assertThat(body.size()).isEqualTo(5);
  }

  @Test
  void evaluatorPayloadsUseSnakeCaseForEveryMultiWordField() throws Exception {
    assertFields(
        new RetryExhausted(attemptId, courseCohortId, learnerId, 5, "2026-10-12T00:00:00Z"),
        "attempt_id",
        "course_cohort_id",
        "learner_id",
        "attempt_count",
        "occurred_at");
    assertFields(
        new EvaluatorRecovered(UUID.randomUUID(), "2026-10-12T00:00:00Z"),
        "incident_id",
        "occurred_at");
    assertFields(
        new EvaluatorUnavailable(
            UUID.randomUUID(),
            UUID.randomUUID(),
            "MODEL_UNAVAILABLE",
            "2026-10-12T00:00:00Z",
            courseCohortId,
            1),
        "incident_id",
        "deployment_id",
        "reason_code",
        "occurred_at",
        "course_cohort_id",
        "affected_attempt_count");
  }

  private void assertFields(Object payload, String... expectedFields) throws Exception {
    JsonNode body = mapper.readTree(mapper.writeValueAsString(payload));

    assertThat(body.properties().stream().map(Map.Entry::getKey))
        .contains(expectedFields)
        .allMatch(field -> !field.matches(".*[A-Z].*"));
  }
}

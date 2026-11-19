package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;

import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ClosedAttempt;
import ar.edu.utn.frc.tup.piv.llm.application.service.team.EvaluationTeamRunner;
import ar.edu.utn.frc.tup.piv.llm.application.service.team.TeamResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.DoubtTeamEvidence;
import ar.edu.utn.frc.tup.piv.llm.domain.scoring.StagedScoringRule.Repetition;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaEventProducer;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/** R2 de punta a punta con la base real: una nota que el equipo deja en duda se guarda, se registra
 * la duda con la evidencia del equipo y se encola SCORE_UNDER_REVIEW, todo en una transacción. */
class EvaluationTeamRetentionIT extends AbstractIntegrationIT {
  private static final String REQUEST_ID = "req-retention-it";
  private static final String TRACEPARENT = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";

  @Autowired private AttemptEvaluationService evaluation;
  @MockitoBean private EvaluationTeamRunner team;
  @MockitoSpyBean private KafkaEventProducer events;

  @BeforeEach
  void clean() {
    jdbc.update("DELETE FROM llm.event_outbox");
  }

  private static TeamResult doubtful() {
    var a = new DoubtTeamEvidence.Side("medium", 70, "el alumno explicó algo");
    var b = new DoubtTeamEvidence.Side("high", 85, "el alumno explicó todo");
    var evidence = new DoubtTeamEvidence(Map.of(
        "clarity", new DoubtTeamEvidence.Dimension(a, b,
            new DoubtTeamEvidence.Arbiter("DOUBT", null, "las dos citas valen")),
        "autonomy", new DoubtTeamEvidence.Dimension(a, a, null)));
    var doubt = new TeamResult.Doubt(
        List.of(new Repetition(Map.of("clarity", 70, "autonomy", 70), 70),
            new Repetition(Map.of("clarity", 70, "autonomy", 70), 70)),
        List.of("clarity"), evidence);
    return result(doubt);
  }

  private static TeamResult firm() {
    return result(null);
  }

  private static TeamResult result(TeamResult.Doubt doubt) {
    return new TeamResult(
        Map.of("autonomy", 70, "clarity", 70, "compliance", 70, "efficiency", 70, "progression", 70), 70,
        new TeamResult.Explanation(Map.of("autonomy", "Turno 1: «a»", "clarity", "Turno 1: «b»",
            "compliance", "Turno 1: «c»", "efficiency", "Turno 1: «d»", "progression", "Turno 1: «e»"),
            new BigDecimal("0.50")),
        new ModelInvocationResult("{}", "fake", "fake-evaluator-v1"), doubt, List.of());
  }

  @Test
  void aDoubtfulNoteIsSavedTheDoubtIsRecordedAndScoreUnderReviewIsEnqueuedTogether() {
    org.mockito.Mockito.when(team.evaluate(any())).thenReturn(doubtful());
    Instant closedAt = Instant.now().minus(Duration.ofHours(1));
    ClosedAttempt attempt = attempt(closedAt);

    evaluate(attempt);

    var doubt = jdbc.queryForMap("SELECT d.state, d.release_due_at, d.disagreeing_dimensions::text AS dims,"
        + " d.team::text AS team, d.organization_id, d.evaluation_id, p.id"
        + " FROM llm.evaluation_doubts d JOIN llm.published_evaluations p ON p.id = d.evaluation_id"
        + " WHERE d.attempt_id = ?", attempt.attemptId());
    assertThat(doubt.get("state")).isEqualTo("UNDER_REVIEW");
    assertThat(doubt.get("dims")).isEqualTo("{clarity}");
    assertThat(((java.sql.Timestamp) doubt.get("release_due_at")).toInstant())
        .isCloseTo(closedAt.plus(Duration.ofHours(20)), org.assertj.core.api.Assertions.within(1, java.time.temporal.ChronoUnit.SECONDS));
    JsonNode teamJson = parse((String) doubt.get("team"));
    assertThat(teamJson.at("/clarity/a/level").asText()).isEqualTo("medium");
    assertThat(teamJson.at("/clarity/b/quote").asText()).isEqualTo("el alumno explicó todo");
    assertThat(teamJson.at("/clarity/arbiter/decision").asText()).isEqualTo("DOUBT");
    assertThat(teamJson.at("/autonomy/arbiter").isMissingNode()).isTrue();
    // Se publica una sola cosa: el aviso de revisión, no la nota.
    assertThat(outboxTypes(attempt)).containsExactly("SCORE_UNDER_REVIEW");
  }

  @Test
  void theScoreUnderReviewEventCarriesTheContractPayloadKeyAndEnvelope() {
    org.mockito.Mockito.when(team.evaluate(any())).thenReturn(doubtful());
    Instant closedAt = Instant.now().minus(Duration.ofHours(2));
    ClosedAttempt attempt = attempt(closedAt);

    evaluate(attempt);

    var row = jdbc.queryForMap("SELECT message_key, topic, producer, payload::text AS payload, request_id,"
        + " traceparent, organization_id FROM llm.event_outbox WHERE event_type = 'SCORE_UNDER_REVIEW'"
        + " AND message_key = ?", attempt.attemptId().toString());
    assertThat(row.get("producer")).isEqualTo("tema-07-llm-service");
    assertThat(row.get("request_id")).isEqualTo(REQUEST_ID);
    assertThat(((String) row.get("traceparent"))).startsWith("00-4bf92f3577b34da6a3ce929d0e0e4736-");
    assertThat(row.get("organization_id")).isEqualTo(ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID);
    JsonNode payload = parse((String) row.get("payload"));
    assertThat(payload.fieldNames()).toIterable()
        .containsExactlyInAnyOrder("attempt_id", "course_cohort_id", "learner_id", "challenge_id", "review_due_at");
    assertThat(payload.get("attempt_id").asText()).isEqualTo(attempt.attemptId().toString());
    assertThat(payload.get("course_cohort_id").asText()).isEqualTo(attempt.courseCohortId().toString());
    assertThat(payload.get("learner_id").asText()).isEqualTo(attempt.learnerId().toString());
    assertThat(payload.get("challenge_id").asText()).isEqualTo(attempt.challengeId().toString());
    String dueAt = payload.get("review_due_at").asText();
    assertThat(dueAt).endsWith("Z");
    assertThat(Instant.parse(dueAt)).isEqualTo(
        jdbc.queryForObject("SELECT release_due_at FROM llm.evaluation_doubts WHERE attempt_id = ?",
            java.sql.Timestamp.class, attempt.attemptId()).toInstant());
  }

  @Test
  void aChallengeLessAttemptCarriesAnExplicitNullChallenge() {
    org.mockito.Mockito.when(team.evaluate(any())).thenReturn(doubtful());
    ClosedAttempt attempt = new ClosedAttempt(UUID.randomUUID(), course(), UUID.randomUUID(), null, transcript(),
        Instant.now());

    evaluate(attempt);

    JsonNode payload = parse(jdbc.queryForObject("SELECT payload::text FROM llm.event_outbox"
        + " WHERE event_type = 'SCORE_UNDER_REVIEW' AND message_key = ?", String.class,
        attempt.attemptId().toString()));
    assertThat(payload.has("challenge_id")).isTrue();
    assertThat(payload.get("challenge_id").isNull()).isTrue();
  }

  @Test
  void withoutMarginTheDoubtIsRecordedAsNotHeldAndTheScoreIsPublished() {
    org.mockito.Mockito.when(team.evaluate(any())).thenReturn(doubtful());
    // El intento cerró hace más de 20 h (la evaluación estuvo diferida): no hay margen para retener.
    ClosedAttempt attempt = attempt(Instant.now().minus(Duration.ofHours(21)));

    evaluate(attempt);

    assertThat(jdbc.queryForObject("SELECT state FROM llm.evaluation_doubts WHERE attempt_id = ?", String.class,
        attempt.attemptId())).isEqualTo("NOT_HELD");
    assertThat(outboxTypes(attempt)).containsExactly("SCORE_CALCULATED");
  }

  @Test
  void aFirmNoteCreatesNoDoubtAndPublishesTheScore() {
    org.mockito.Mockito.when(team.evaluate(any())).thenReturn(firm());
    ClosedAttempt attempt = attempt(Instant.now());

    evaluate(attempt);

    assertThat(jdbc.queryForObject("SELECT count(*) FROM llm.evaluation_doubts WHERE attempt_id = ?", Integer.class,
        attempt.attemptId())).isZero();
    assertThat(outboxTypes(attempt)).containsExactly("SCORE_CALCULATED");
  }

  @Test
  void ifTheEventCannotBeEnqueuedNeitherTheEvaluationNorTheDoubtRemain() {
    org.mockito.Mockito.when(team.evaluate(any())).thenReturn(doubtful());
    doThrow(new IllegalStateException("outbox caído")).when(events)
        .enqueueForCourse(any(), any(), eq("SCORE_UNDER_REVIEW"), any(), any());
    ClosedAttempt attempt = attempt(Instant.now());

    evaluate(attempt);

    assertThat(jdbc.queryForObject("SELECT count(*) FROM llm.published_evaluations WHERE attempt_id = ?",
        Integer.class, attempt.attemptId())).isZero();
    assertThat(jdbc.queryForObject("SELECT count(*) FROM llm.evaluation_doubts WHERE attempt_id = ?",
        Integer.class, attempt.attemptId())).isZero();
    assertThat(outboxTypes(attempt)).doesNotContain("SCORE_UNDER_REVIEW", "SCORE_CALCULATED");
  }

  private void evaluate(ClosedAttempt attempt) {
    org.slf4j.MDC.put(ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext.REQUEST_ID_MDC_KEY, REQUEST_ID);
    org.slf4j.MDC.put(ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext.TRACEPARENT_MDC_KEY, TRACEPARENT);
    try {
      evaluation.evaluate(attempt);
    } finally {
      org.slf4j.MDC.clear();
    }
  }

  private ClosedAttempt attempt(Instant closedAt) {
    return new ClosedAttempt(UUID.randomUUID(), course(), UUID.randomUUID(), UUID.randomUUID(), transcript(), closedAt);
  }

  private UUID course() {
    UUID course = UUID.randomUUID();
    ownCourse(course);
    return course;
  }

  private ArrayNode transcript() {
    ArrayNode transcript = json.createArrayNode();
    transcript.addObject().put("role", "user").put("content", "pregunto por la recursion");
    return transcript;
  }

  private List<String> outboxTypes(ClosedAttempt attempt) {
    return jdbc.queryForList("SELECT event_type FROM llm.event_outbox WHERE message_key = ? ORDER BY event_type",
        String.class, attempt.attemptId().toString());
  }

  private JsonNode parse(String text) {
    try {
      return json.readTree(text);
    } catch (Exception unreadable) {
      throw new IllegalStateException(unreadable);
    }
  }
}

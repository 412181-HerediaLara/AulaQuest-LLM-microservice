package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.evaluation;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.model.LearnerEvaluation;
import ar.edu.utn.frc.tup.piv.llm.application.model.TeacherEvaluationDetail;
import ar.edu.utn.frc.tup.piv.llm.application.model.TeacherEvaluationPage;
import ar.edu.utn.frc.tup.piv.llm.application.model.TeacherEvaluationState;
import ar.edu.utn.frc.tup.piv.llm.application.model.TeacherEvaluationSummary;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Fija el JSON del cable docente: snake_case, campos sin valor omitidos y sin claves internas. */
class TeacherEvaluationJsonTest {
  private static final List<String> FORBIDDEN =
      List.of("effective_prompt", "effectivePrompt", "anchors", "criteria", "criterion", "time_between");

  private final ObjectMapper mapper =
      new ObjectMapper()
          .registerModule(new JavaTimeModule())
          .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
          .setDefaultPropertyInclusion(JsonInclude.Include.NON_NULL);
  private final UUID attempt = UUID.randomUUID();

  @Test
  void aPublishedSummaryHasScoreAndConfidenceButNoDeferralFields() throws Exception {
    var row =
        new TeacherEvaluationSummary(
            attempt,
            UUID.randomUUID(),
            TeacherEvaluationState.PUBLISHED,
            Instant.parse("2026-10-08T10:00:00Z"),
            new TeacherEvaluationSummary.Outcome(80, new BigDecimal("0.90"), List.of()),
            new TeacherEvaluationSummary.Deferral(null, null));

    JsonNode json = json(TeacherEvaluationPageResponse.from(new TeacherEvaluationPage(List.of(row), 1, 0, 20)));

    JsonNode item = json.get("items").get(0);
    assertThat(item.fieldNames()).toIterable()
        .containsExactlyInAnyOrder(
            "attempt_id", "learner_id", "state", "evaluated_at", "score", "confidence", "needs_review");
    assertThat(item.get("needs_review").asBoolean()).isFalse();
    assertThat(item.get("evaluated_at").asText()).isEqualTo("2026-10-08T10:00:00Z");
    assertThat(json.get("total").asInt()).isEqualTo(1);
  }

  @Test
  void aDeferredSummaryHasNoScoreOrConfidence() throws Exception {
    var row =
        new TeacherEvaluationSummary(
            attempt,
            UUID.randomUUID(),
            TeacherEvaluationState.DEFERRED,
            Instant.now(),
            new TeacherEvaluationSummary.Outcome(null, null, List.of()),
            new TeacherEvaluationSummary.Deferral(3, "PROVIDER_DOWN"));

    JsonNode item = json(TeacherEvaluationSummaryResponse.from(row));

    assertThat(item.fieldNames()).toIterable()
        .containsExactlyInAnyOrder(
            "attempt_id", "learner_id", "state", "evaluated_at", "retry_count", "last_reason", "needs_review");
  }

  /** Tarea #5029: la marca va siempre como booleano y las señales solo cuando hay. */
  @Test
  void aFlaggedSummaryCarriesTheMarkAndItsSignals() throws Exception {
    var row =
        new TeacherEvaluationSummary(
            attempt,
            UUID.randomUUID(),
            TeacherEvaluationState.PUBLISHED,
            Instant.now(),
            new TeacherEvaluationSummary.Outcome(
                80, new BigDecimal("0.90"), List.of("score_instruction", "block_escape")),
            new TeacherEvaluationSummary.Deferral(null, null));

    JsonNode item = json(TeacherEvaluationSummaryResponse.from(row));

    assertThat(item.get("needs_review").asBoolean()).isTrue();
    assertThat(item.get("review_signals"))
        .extracting(JsonNode::asText)
        .containsExactly("score_instruction", "block_escape");
  }

  @Test
  void aPublishedDetailIsSnakeCaseAndHasNoInternals() throws Exception {
    UUID rubric = UUID.randomUUID();
    var detail =
        new TeacherEvaluationDetail(
            new TeacherEvaluationDetail.Header(
                attempt, UUID.randomUUID(), UUID.randomUUID(), TeacherEvaluationState.PUBLISHED, Instant.now(), "h"),
            new TeacherEvaluationDetail.Outcome(80, new BigDecimal("0.90"), "req", "tp"),
            new TeacherEvaluationDetail.Versions(rubric, "MODULAR_CUSTOM", "fake", "m1", "p1", "pol1"),
            new TeacherEvaluationDetail.Deferral(null, null, null),
            new TeacherEvaluationDetail.Transcript(
                List.of(mapper.createObjectNode().put("content", "hola")), 1, 0, 20),
            List.of(new LearnerEvaluation.Dimension("clarity", "Claridad", new BigDecimal("60"), 80, null)));

    JsonNode json = json(TeacherAttemptEvaluationResponse.from(detail));

    assertThat(json.fieldNames()).toIterable()
        .containsExactlyInAnyOrder(
            "attempt_id", "course_cohort_id", "learner_id", "state", "evaluated_at",
            "evaluated_content_hash", "score", "confidence", "request_id", "traceparent",
            "rubric_version_id", "rubric_kind", "provider", "model_version_id", "prompt_version",
            "policy_version", "transcript", "dimensions");
    assertThat(json.get("transcript").get("items").get(0).get("content").asText()).isEqualTo("hola");
    assertThat(json.get("dimensions").get(0).has("justification")).isFalse();
    for (String forbidden : FORBIDDEN) {
      assertThat(json.toString()).doesNotContain(forbidden);
    }
  }

  @Test
  void anUncalibratedDetailSaysSoAndACalibratedOneOmitsTheField() throws Exception {
    JsonNode uncalibrated = json(TeacherAttemptEvaluationResponse.from(detailWithUncalibrated(true)));
    JsonNode calibrated = json(TeacherAttemptEvaluationResponse.from(detailWithUncalibrated(false)));

    assertThat(uncalibrated.get("uncalibrated").asBoolean()).isTrue();
    assertThat(calibrated.has("uncalibrated")).isFalse();
  }

  private TeacherEvaluationDetail detailWithUncalibrated(boolean uncalibrated) {
    return new TeacherEvaluationDetail(
        new TeacherEvaluationDetail.Header(
            attempt, UUID.randomUUID(), UUID.randomUUID(), TeacherEvaluationState.PUBLISHED, Instant.now(), "h"),
        new TeacherEvaluationDetail.Outcome(80, new BigDecimal("0.90"), "req", "tp", List.of(),
            new TeacherEvaluationDetail.Review(null, uncalibrated)),
        new TeacherEvaluationDetail.Versions(UUID.randomUUID(), "MODULAR_CUSTOM", "fake", "m1", "p1", "pol1"),
        new TeacherEvaluationDetail.Deferral(null, null, null),
        new TeacherEvaluationDetail.Transcript(List.of(), 0, 0, 20),
        List.of());
  }

  @Test
  void anExhaustedDetailKeepsOnlyIdentityHistoryAndAnEmptyTranscript() throws Exception {
    UUID incident = UUID.randomUUID();
    var detail =
        new TeacherEvaluationDetail(
            new TeacherEvaluationDetail.Header(
                attempt, UUID.randomUUID(), UUID.randomUUID(), TeacherEvaluationState.RETRY_EXHAUSTED, Instant.now(), null),
            new TeacherEvaluationDetail.Outcome(null, null, null, null),
            new TeacherEvaluationDetail.Versions(null, null, null, null, null, null),
            new TeacherEvaluationDetail.Deferral(5, "PROVIDER_DOWN", incident),
            new TeacherEvaluationDetail.Transcript(List.of(), 0, 0, 20),
            List.of());

    JsonNode json = json(TeacherAttemptEvaluationResponse.from(detail));

    assertThat(json.fieldNames()).toIterable()
        .containsExactlyInAnyOrder(
            "attempt_id", "course_cohort_id", "learner_id", "state", "evaluated_at",
            "retry_count", "last_reason", "incident_id", "transcript", "dimensions");
    assertThat(json.get("incident_id").asText()).isEqualTo(incident.toString());
    assertThat(json.get("transcript").get("items")).isEmpty();
    assertThat(json.get("transcript").get("total").asInt()).isZero();
    assertThat(json.get("dimensions")).isEmpty();
  }

  private JsonNode json(Object value) throws Exception {
    return mapper.readTree(mapper.writeValueAsString(value));
  }
}

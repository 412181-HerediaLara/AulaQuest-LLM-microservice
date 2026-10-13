package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.evaluation;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.model.AppealPage;
import ar.edu.utn.frc.tup.piv.llm.application.model.AppealStatus;
import ar.edu.utn.frc.tup.piv.llm.application.model.AppealSummary;
import ar.edu.utn.frc.tup.piv.llm.application.model.CorrectionOrigin;
import ar.edu.utn.frc.tup.piv.llm.application.model.CorrectionOutcome;
import ar.edu.utn.frc.tup.piv.llm.application.model.EvaluationAppeal;
import ar.edu.utn.frc.tup.piv.llm.application.model.EvaluationCorrection;
import ar.edu.utn.frc.tup.piv.llm.application.model.LearnerEvaluation;
import ar.edu.utn.frc.tup.piv.llm.application.model.ScoreCorrectedEvent;
import ar.edu.utn.frc.tup.piv.llm.application.model.ScoreSnapshot;
import ar.edu.utn.frc.tup.piv.llm.application.model.TeacherEvaluationDetail;
import ar.edu.utn.frc.tup.piv.llm.application.model.TeacherEvaluationState;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.EventOutboxRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Fija el JSON de la apelación y la corrección: snake_case, campos sin valor omitidos. */
class AppealJsonTest {
  private final ObjectMapper mapper =
      new ObjectMapper()
          .registerModule(new JavaTimeModule())
          .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
          .setDefaultPropertyInclusion(JsonInclude.Include.NON_NULL);
  private final UUID attempt = UUID.randomUUID();
  private final UUID learner = UUID.randomUUID();
  private final Instant now = Instant.parse("2026-10-09T10:00:00Z");

  private EvaluationAppeal appeal() {
    return new EvaluationAppeal(
        UUID.randomUUID(), UUID.randomUUID(),
        new EvaluationAppeal.Owner(attempt, UUID.randomUUID(), learner), "no coincide", now);
  }

  private EvaluationCorrection correction(CorrectionOutcome outcome, UUID appealId) {
    Map<String, Integer> before = new LinkedHashMap<>();
    before.put("clarity", 70);
    return new EvaluationCorrection(
        UUID.randomUUID(),
        new EvaluationCorrection.Target(UUID.randomUUID(), attempt, UUID.randomUUID(), learner),
        new EvaluationCorrection.Decision(
            appealId, UUID.randomUUID(), CorrectionOrigin.AUDIT_SAMPLE, outcome, "motivo"),
        new ScoreSnapshot(70, before),
        new ScoreSnapshot(70, before),
        now);
  }

  @Test
  void theLearnerSeesAnOpenAppealWithoutTeacherOnlyFields() throws Exception {
    JsonNode json = json(AppealResponse.opened(appeal()));

    assertThat(json.fieldNames()).toIterable()
        .containsExactlyInAnyOrder("appeal_id", "attempt_id", "status", "reason", "created_at");
    assertThat(json.get("status").asText()).isEqualTo("OPEN");
    assertThat(json.get("created_at").asText()).isEqualTo("2026-10-09T10:00:00Z");
  }

  @Test
  void theTeacherListingAddsTheLearnerAndTheOriginalScore() throws Exception {
    var page = new AppealPage(List.of(new AppealSummary(appeal(), AppealStatus.REJECTED, 64)), 1, 0, 20);

    JsonNode json = json(AppealPageResponse.from(page));

    JsonNode item = json.get("items").get(0);
    assertThat(item.fieldNames()).toIterable()
        .containsExactlyInAnyOrder(
            "appeal_id", "attempt_id", "learner_id", "status", "reason", "original_score", "created_at");
    assertThat(item.get("status").asText()).isEqualTo("REJECTED");
    assertThat(item.get("original_score").asInt()).isEqualTo(64);
    assertThat(json.get("total").asInt()).isEqualTo(1);
  }

  @Test
  void aCorrectionIsSnakeCaseAndOmitsTheAppealWhenThereIsNone() throws Exception {
    JsonNode json = json(CorrectionResponse.from(correction(CorrectionOutcome.CORRECTED, null)));

    assertThat(json.fieldNames()).toIterable()
        .containsExactlyInAnyOrder(
            "correction_id", "teacher_id", "origin", "outcome", "previous_score", "new_score",
            "previous_dimensions", "new_dimensions", "reason", "created_at");
    assertThat(json.get("new_dimensions").get("clarity").asInt()).isEqualTo(70);
  }

  @Test
  void aCorrectionByAppealCarriesTheAppealId() throws Exception {
    UUID appealId = UUID.randomUUID();

    JsonNode json = json(CorrectionResponse.from(correction(CorrectionOutcome.UPHELD, appealId)));

    assertThat(json.get("appeal_id").asText()).isEqualTo(appealId.toString());
  }

  @Test
  void theLearnerViewShowsCurrentScoreOnlyWhenTheTeacherCorrectedTheGrade() throws Exception {
    var plain = new LearnerEvaluation(
        attempt, UUID.randomUUID(), new LearnerEvaluation.Summary(70, UUID.randomUUID(), now), null, List.of());
    var corrected = new LearnerEvaluation(
        attempt, UUID.randomUUID(), new LearnerEvaluation.Summary(70, UUID.randomUUID(), now, 85), null, List.of());

    JsonNode withoutIt = json(AttemptEvaluationResponse.from(plain));
    JsonNode withIt = json(AttemptEvaluationResponse.from(corrected));

    assertThat(withoutIt.has("current_score")).isFalse();
    assertThat(withIt.get("current_score").asInt()).isEqualTo(85);
    assertThat(withIt.get("score").asInt()).isEqualTo(70);
  }

  @Test
  void theTeacherDetailListsCorrectionsOnlyWhenThereAreSome() throws Exception {
    var header = new TeacherEvaluationDetail.Header(
        attempt, UUID.randomUUID(), learner, TeacherEvaluationState.PUBLISHED, now, "h");
    var versions = new TeacherEvaluationDetail.Versions(UUID.randomUUID(), "MODULAR_CUSTOM", "f", "m", "p", "q");
    var deferral = new TeacherEvaluationDetail.Deferral(null, null, null);
    var transcript = new TeacherEvaluationDetail.Transcript(List.of(), 0, 0, 20);
    var dimensions = List.of(new LearnerEvaluation.Dimension("clarity", "Claridad", new BigDecimal("60"), 70, null));
    var plain = new TeacherEvaluationDetail(
        header, new TeacherEvaluationDetail.Outcome(70, null, "r", "t"), versions, deferral, transcript, dimensions);
    var corrected = new TeacherEvaluationDetail(
        header,
        new TeacherEvaluationDetail.Outcome(70, null, "r", "t", List.of(correction(CorrectionOutcome.CORRECTED, null))),
        versions, deferral, transcript, dimensions);

    JsonNode withoutIt = json(TeacherAttemptEvaluationResponse.from(plain));
    JsonNode withIt = json(TeacherAttemptEvaluationResponse.from(corrected));

    assertThat(withoutIt.has("corrections")).isFalse();
    assertThat(withIt.get("corrections")).hasSize(1);
    assertThat(withIt.get("corrections").get(0).get("reason").asText()).isEqualTo("motivo");
    assertThat(withIt.get("score").asInt()).isEqualTo(70);
  }

  @Test
  void theEventPayloadIsFlatSnakeCaseAndHasNoReason() throws Exception {
    var event = new ScoreCorrectedEvent(
        new ScoreCorrectedEvent.Identity(attempt, UUID.randomUUID(), learner),
        new ScoreCorrectedEvent.Details(
            UUID.randomUUID(), UUID.randomUUID(), 70, 85, Map.of("clarity", 85), "APPEAL"));

    // El evento no pasa por el serializador HTTP: sale por el outbox, que decide el nombre del cable.
    JsonNode json =
        mapper.readTree(
            EventOutboxRepository.snakeCasePayloadMapper(new ObjectMapper()).writeValueAsString(event));

    assertThat(json.fieldNames()).toIterable()
        .containsExactlyInAnyOrder(
            "attempt_id", "course_cohort_id", "learner_id", "correction_id", "rubric_version_id",
            "previous_score", "score", "dimensions", "origin");
    assertThat(json.toString()).doesNotContain("reason");
  }

  private JsonNode json(Object value) throws Exception {
    return mapper.readTree(mapper.writeValueAsString(value));
  }
}

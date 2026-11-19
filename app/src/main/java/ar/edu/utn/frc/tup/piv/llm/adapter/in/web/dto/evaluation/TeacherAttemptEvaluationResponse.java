package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.evaluation;

import ar.edu.utn.frc.tup.piv.llm.application.model.TeacherEvaluationDetail;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

// Detalle docente de un intento en el cable HTTP, en snake_case. Los campos
// sin valor se omiten. No incluye el prompt efectivo ni la rúbrica con anclas.
public record TeacherAttemptEvaluationResponse(
    @JsonProperty("attempt_id") UUID attemptId,
    @JsonProperty("course_cohort_id") UUID courseCohortId,
    @JsonProperty("learner_id") UUID learnerId,
    String state,
    @JsonProperty("evaluated_at") Instant evaluatedAt,
    @JsonProperty("evaluated_content_hash") String evaluatedContentHash,
    Integer score,
    BigDecimal confidence,
    @JsonProperty("request_id") String requestId,
    String traceparent,
    @JsonProperty("rubric_version_id") UUID rubricVersionId,
    @JsonProperty("rubric_kind") String rubricKind,
    String provider,
    @JsonProperty("model_version_id") String modelVersionId,
    @JsonProperty("prompt_version") String promptVersion,
    @JsonProperty("policy_version") String policyVersion,
    @JsonProperty("retry_count") Integer retryCount,
    @JsonProperty("last_reason") String lastReason,
    @JsonProperty("incident_id") UUID incidentId,
    Transcript transcript,
    List<AttemptEvaluationResponse.DimensionResponse> dimensions,
    List<CorrectionResponse> corrections,
    @JsonProperty("ai_doubt") AiDoubtResponse aiDoubt,
    Boolean uncalibrated) {

  /** @param detail detalle docente del intento
   * @return el DTO de frontera equivalente */
  public static TeacherAttemptEvaluationResponse from(TeacherEvaluationDetail detail) {
    var header = detail.header();
    var outcome = detail.outcome();
    var versions = detail.versions();
    var deferral = detail.deferral();
    var transcript = detail.transcript();
    return new TeacherAttemptEvaluationResponse(
        header.attemptId(),
        header.courseCohortId(),
        header.learnerId(),
        header.state().name(),
        header.evaluatedAt(),
        header.evaluatedContentHash(),
        outcome.score(),
        outcome.confidence(),
        outcome.requestId(),
        outcome.traceparent(),
        versions.rubricVersionId(),
        versions.rubricKind(),
        versions.provider(),
        versions.modelVersionId(),
        versions.promptVersion(),
        versions.policyVersion(),
        deferral.retryCount(),
        deferral.lastReason(),
        deferral.incidentId(),
        new Transcript(transcript.items(), transcript.total(), transcript.page(), transcript.size()),
        detail.dimensions().stream()
            .map(
                dimension ->
                    new AttemptEvaluationResponse.DimensionResponse(
                        dimension.key(),
                        dimension.label(),
                        dimension.weight(),
                        dimension.score(),
                        dimension.justification()))
            .toList(),
        outcome.corrections().isEmpty()
            ? null
            : outcome.corrections().stream().map(CorrectionResponse::from).toList(),
        AiDoubtResponse.from(outcome.aiDoubt()),
        outcome.uncalibrated() ? Boolean.TRUE : null);
  }

  /** @param items elementos de la página, tal como se guardaron
   * @param total elementos de la transcripción completa
   * @param page número de página, desde 0
   * @param size tamaño de página pedido */
  public record Transcript(List<JsonNode> items, int total, int page, int size) { }
}

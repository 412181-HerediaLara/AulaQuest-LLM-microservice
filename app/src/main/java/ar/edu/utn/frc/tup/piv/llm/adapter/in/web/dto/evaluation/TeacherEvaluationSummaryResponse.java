package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.evaluation;

import ar.edu.utn.frc.tup.piv.llm.application.model.TeacherEvaluationSummary;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

// Fila del listado docente en el cable HTTP, en snake_case. Los campos sin
// valor (nota, historial de diferimiento o señales de revisión) se omiten;
// needs_review va siempre. uncalibrated solo viaja cuando es verdadero: la nota
// salió de la rúbrica vigente, sin una calibración del curso que la respalde.
public record TeacherEvaluationSummaryResponse(
    @JsonProperty("attempt_id") UUID attemptId,
    @JsonProperty("learner_id") UUID learnerId,
    String state,
    @JsonProperty("evaluated_at") Instant evaluatedAt,
    Integer score,
    BigDecimal confidence,
    @JsonProperty("retry_count") Integer retryCount,
    @JsonProperty("last_reason") String lastReason,
    @JsonProperty("needs_review") boolean needsReview,
    @JsonProperty("review_signals") List<String> reviewSignals,
    @JsonProperty("ai_doubt") AiDoubtResponse aiDoubt,
    Boolean uncalibrated) {

  /** @param summary fila del listado
   * @return el DTO de frontera equivalente */
  public static TeacherEvaluationSummaryResponse from(TeacherEvaluationSummary summary) {
    return new TeacherEvaluationSummaryResponse(
        summary.attemptId(),
        summary.learnerId(),
        summary.state().name(),
        summary.evaluatedAt(),
        summary.outcome().score(),
        summary.outcome().confidence(),
        summary.deferral().retryCount(),
        summary.deferral().lastReason(),
        !summary.outcome().reviewSignals().isEmpty(),
        summary.outcome().reviewSignals().isEmpty() ? null : summary.outcome().reviewSignals(),
        AiDoubtResponse.from(summary.outcome().aiDoubt()),
        summary.outcome().uncalibrated() ? Boolean.TRUE : null);
  }
}

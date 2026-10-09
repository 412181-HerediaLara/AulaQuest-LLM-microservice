package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.evaluation;

import ar.edu.utn.frc.tup.piv.llm.application.model.EvaluationCorrection;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

// Corrección docente en el cable HTTP, en snake_case.
// La evaluación original no cambia.
public record CorrectionResponse(
    @JsonProperty("correction_id") UUID correctionId,
    @JsonProperty("appeal_id") UUID appealId,
    @JsonProperty("teacher_id") UUID teacherId,
    String origin,
    String outcome,
    @JsonProperty("previous_score") int previousScore,
    @JsonProperty("new_score") int newScore,
    @JsonProperty("previous_dimensions") Map<String, Integer> previousDimensions,
    @JsonProperty("new_dimensions") Map<String, Integer> newDimensions,
    String reason,
    @JsonProperty("created_at") Instant createdAt) {

  /** @param correction corrección registrada
   * @return el DTO de frontera equivalente */
  public static CorrectionResponse from(EvaluationCorrection correction) {
    var decision = correction.decision();
    return new CorrectionResponse(
        correction.id(),
        decision.appealId(),
        decision.teacherId(),
        decision.origin().name(),
        decision.outcome().name(),
        correction.previous().score(),
        correction.next().score(),
        correction.previous().dimensions(),
        correction.next().dimensions(),
        decision.reason(),
        correction.createdAt());
  }
}

package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.evaluation;

import ar.edu.utn.frc.tup.piv.llm.application.model.AppealStatus;
import ar.edu.utn.frc.tup.piv.llm.application.model.AppealSummary;
import ar.edu.utn.frc.tup.piv.llm.application.model.EvaluationAppeal;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import java.util.UUID;

// Apelación en el cable HTTP, en snake_case. El learner_id y el
// original_score solo salen en el listado docente.
public record AppealResponse(
    @JsonProperty("appeal_id") UUID appealId,
    @JsonProperty("attempt_id") UUID attemptId,
    @JsonProperty("learner_id") UUID learnerId,
    String status,
    String reason,
    @JsonProperty("original_score") Integer originalScore,
    @JsonProperty("created_at") Instant createdAt) {

  /** @param appeal apelación recién registrada
   * @return su vista para el alumno: siempre abierta */
  public static AppealResponse opened(EvaluationAppeal appeal) {
    return new AppealResponse(
        appeal.id(),
        appeal.owner().attemptId(),
        null,
        AppealStatus.OPEN.name(),
        appeal.reason(),
        null,
        appeal.createdAt());
  }

  /** @param summary fila del listado docente
   * @return su vista para el docente */
  public static AppealResponse from(AppealSummary summary) {
    var appeal = summary.appeal();
    return new AppealResponse(
        appeal.id(),
        appeal.owner().attemptId(),
        appeal.owner().learnerId(),
        summary.status().name(),
        appeal.reason(),
        summary.originalScore(),
        appeal.createdAt());
  }
}

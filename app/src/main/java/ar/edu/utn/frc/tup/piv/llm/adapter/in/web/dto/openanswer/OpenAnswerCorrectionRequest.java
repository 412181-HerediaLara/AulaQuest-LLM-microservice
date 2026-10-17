package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.openanswer;

import ar.edu.utn.frc.tup.piv.llm.application.service.openanswer.OpenAnswerCorrectionCommand;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.UUID;

// Cuerpo de POST /v1/courses/{courseCohortId}/open-answer-corrections.
/** @param questionStatement enunciado de la pregunta
 * @param studentAnswer respuesta del alumno
 * @param referenceAnswer respuesta modelo, opcional
 * @param origin pregunta generada de la que salió el ítem, opcional
 * @param tolerance umbrales de la pregunta, opcionales */
public record OpenAnswerCorrectionRequest(
    @JsonProperty("question_statement") String questionStatement,
    @JsonProperty("student_answer") String studentAnswer,
    @JsonProperty("reference_answer") String referenceAnswer,
    @JsonProperty("origin") Origin origin,
    @JsonProperty("tolerance") Tolerance tolerance) {

  /** Arma el pedido para el caso de uso.
   * @param courseCohortId cohorte de la ruta
   * @return el pedido de corrección */
  public OpenAnswerCorrectionCommand toCommand(UUID courseCohortId) {
    return new OpenAnswerCorrectionCommand(
        courseCohortId,
        questionStatement,
        studentAnswer,
        referenceAnswer,
        origin == null ? null : origin.toCommand(),
        tolerance == null ? null : tolerance.toCommand());
  }

  // Origen de la pregunta: el mismo que guarda el ítem de Tema 04 (HU84).
  /** @param generationRequestId pedido de generación
   * @param position posición de la pregunta */
  public record Origin(
      @JsonProperty("generation_request_id") UUID generationRequestId,
      @JsonProperty("position") Integer position) {

    /** @return el origen para el caso de uso */
    OpenAnswerCorrectionCommand.Origin toCommand() {
      return new OpenAnswerCorrectionCommand.Origin(generationRequestId, position);
    }
  }

  // Umbrales de la pregunta; un campo ausente toma el valor del curso.
  /** @param acceptCoverage cobertura desde la que se sugiere correcta
   * @param rejectCoverage cobertura debajo de la cual no hay cobertura
   * @param maxEditDistance tope de typos */
  public record Tolerance(
      @JsonProperty("accept_coverage") Double acceptCoverage,
      @JsonProperty("reject_coverage") Double rejectCoverage,
      @JsonProperty("max_edit_distance") Integer maxEditDistance) {

    /** @return los umbrales para el caso de uso */
    OpenAnswerCorrectionCommand.Tolerance toCommand() {
      return new OpenAnswerCorrectionCommand.Tolerance(
          acceptCoverage, rejectCoverage, maxEditDistance);
    }
  }
}

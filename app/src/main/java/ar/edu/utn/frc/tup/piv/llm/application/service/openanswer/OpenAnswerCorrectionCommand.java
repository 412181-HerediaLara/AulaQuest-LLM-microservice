package ar.edu.utn.frc.tup.piv.llm.application.service.openanswer;

import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.GradingCriterion;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.GradingPenalty;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.TeacherKeyTerm;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import java.util.UUID;

// Pedido de corrección tal como llega, antes de validarlo. Nunca trae datos
// del alumno: solo su respuesta, que es dato y nunca instrucción.
// `//` y no Javadoc: PMD CommentSize topa el Javadoc en 6 líneas.
// - courseCohortId: cohorte de la ruta.
// - questionStatement: enunciado de la pregunta.
// - studentAnswer: respuesta del alumno.
// - referenceAnswer: respuesta modelo, opcional.
// - origin: pregunta generada de la que salió el ítem, opcional.
// - tolerance: umbrales de la pregunta, opcionales.
// - gradingInstructions: rúbrica o instrucción del docente, opcional.
// - rubricRef: rúbrica predefinida de la que salió, opcional.
// - criteria: criterios con peso de la rúbrica, opcionales (2026-10-31).
// - aiCorrection: false si el docente apagó la IA en la pregunta; null o
//   true dejan decidir al modo del curso (2026-11-03). Sin él, el JSON del
//   fingerprint queda igual que antes.
// - teacherContext: aclaración del docente para el camino con IA (re-análisis,
//   2026-11-09); nunca va a logs. El fingerprint la toma recortada y sin
//   ella si viene en blanco o con la IA apagada.
// - penalties: penalizaciones de la pregunta, opcionales (2026-11-12). Sin
//   ellas (null o vacía), el JSON del fingerprint queda igual que antes.
// - keyTerms: términos del docente con sus sinónimos (2026-11-19); reemplazan
//   a los automáticos. Sin ellos, el fingerprint queda igual que antes.
public record OpenAnswerCorrectionCommand(
    UUID courseCohortId,
    String questionStatement,
    String studentAnswer,
    String referenceAnswer,
    Origin origin,
    Tolerance tolerance,
    String gradingInstructions,
    RubricRef rubricRef,
    List<GradingCriterion> criteria,
    @JsonInclude(JsonInclude.Include.NON_NULL) Boolean aiCorrection,
    @JsonInclude(JsonInclude.Include.NON_EMPTY) String teacherContext,
    @JsonInclude(JsonInclude.Include.NON_EMPTY) List<GradingPenalty> penalties,
    @JsonInclude(JsonInclude.Include.NON_EMPTY) List<TeacherKeyTerm> keyTerms) {

  /** @return true salvo que el docente haya apagado la IA en la pregunta */
  public boolean aiRequested() {
    return !Boolean.FALSE.equals(aiCorrection);
  }

  // Rúbrica predefinida de la que salió grading_instructions; solo informativa.
  /** @param id identificador de la rúbrica predefinida
   * @param version versión de la rúbrica predefinida */
  public record RubricRef(String id, Integer version) { }

  // Origen tal como llega; se valida antes de usarlo.
  /** @param generationRequestId pedido de generación
   * @param position posición de la pregunta */
  public record Origin(UUID generationRequestId, Integer position) { }

  // Umbrales de la pregunta; un campo nulo toma el valor por defecto.
  /** @param acceptCoverage cobertura desde la que se sugiere correcta
   * @param rejectCoverage cobertura debajo de la cual no hay cobertura
   * @param maxEditDistance tope de typos */
  public record Tolerance(Double acceptCoverage, Double rejectCoverage, Integer maxEditDistance) { }
}

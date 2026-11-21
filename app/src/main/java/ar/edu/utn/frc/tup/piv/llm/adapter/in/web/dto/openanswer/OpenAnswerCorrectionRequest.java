package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.openanswer;

import ar.edu.utn.frc.tup.piv.llm.application.service.openanswer.OpenAnswerCorrectionCommand;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.GradingCriterion;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.GradingPenalty;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.TeacherKeyTerm;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

// Cuerpo de POST /v1/courses/{courseCohortId}/open-answer-corrections.
// `//` y no Javadoc: PMD CommentSize topa el Javadoc en 6 líneas.
// - questionStatement: enunciado de la pregunta.
// - studentAnswer: respuesta del alumno.
// - referenceAnswer: respuesta modelo, opcional.
// - origin: pregunta generada de la que salió el ítem, opcional.
// - tolerance: umbrales de la pregunta, opcionales.
// - gradingInstructions: rúbrica o instrucción del docente, opcional.
// - rubricRef: rúbrica predefinida de la que salió, opcional.
// - criteria: criterios con nombre, descripción y peso, opcionales (4.36.0).
// - aiCorrection: false para corregir solo sin IA, opcional (4.48.0).
// - teacherContext: aclaración del docente, solo con IA, opcional (4.71.0).
// - penalties: penalizaciones con nombre, descripción y peso, opcionales (4.80.0).
// - keyTerms: términos del docente con sinónimos, opcionales (4.110.0).
public record OpenAnswerCorrectionRequest(
    @JsonProperty("question_statement") String questionStatement,
    @JsonProperty("student_answer") String studentAnswer,
    @JsonProperty("reference_answer") String referenceAnswer,
    @JsonProperty("origin") Origin origin,
    @JsonProperty("tolerance") Tolerance tolerance,
    @JsonProperty("grading_instructions") String gradingInstructions,
    @JsonProperty("rubric_ref") RubricRef rubricRef,
    @JsonProperty("criteria") List<Criterion> criteria,
    @JsonProperty("ai_correction") Boolean aiCorrection,
    @JsonProperty("teacher_context") String teacherContext,
    @JsonProperty("penalties") List<Penalty> penalties,
    @JsonProperty("key_terms") List<KeyTerm> keyTerms) {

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
        tolerance == null ? null : tolerance.toCommand(),
        gradingInstructions,
        rubricRef == null ? null : rubricRef.toCommand(),
        criteria == null ? null : criteria.stream().map(Criterion::toDomain).toList(),
        aiCorrection,
        teacherContext,
        penalties == null ? null : penalties.stream().map(Penalty::toDomain).toList(),
        keyTerms == null ? null : keyTerms.stream().map(KeyTerm::toDomain).toList());
  }

  // Criterio de la rúbrica (registro 2026-10-31); lo valida el caso de uso.
  // Un elemento null llega como null para que el rechazo diga su posición.
  /** @param key identificador dentro de la pregunta
   * @param name nombre visible
   * @param description qué evalúa
   * @param weight peso; los de la rúbrica suman 100 */
  public record Criterion(
      @JsonProperty("key") String key,
      @JsonProperty("name") String name,
      @JsonProperty("description") String description,
      @JsonProperty("weight") BigDecimal weight) {

    static GradingCriterion toDomain(Criterion criterion) {
      return criterion == null ? null
          : new GradingCriterion(criterion.key(), criterion.name(), criterion.description(), criterion.weight());
    }
  }

  // Penalización de la pregunta (registro 2026-11-12); la valida el caso de
  // uso. Un elemento null llega como null para que el rechazo diga su posición.
  /** @param key identificador dentro de la pregunta
   * @param name nombre visible
   * @param description qué regla controla
   * @param weight cuánto de la pregunta descuenta como máximo */
  public record Penalty(
      @JsonProperty("key") String key,
      @JsonProperty("name") String name,
      @JsonProperty("description") String description,
      @JsonProperty("weight") BigDecimal weight) {

    static GradingPenalty toDomain(Penalty penalty) {
      return penalty == null ? null
          : new GradingPenalty(penalty.key(), penalty.name(), penalty.description(), penalty.weight());
    }
  }

  // Término clave del docente (registro 2026-11-19); lo valida el caso de uso.
  // Un elemento null llega como null para que el rechazo diga su posición.
  /** @param term término como lo escribió el docente
   * @param synonyms otras formas que cuentan como el término */
  public record KeyTerm(
      @JsonProperty("term") String term,
      @JsonProperty("synonyms") List<String> synonyms) {

    static TeacherKeyTerm toDomain(KeyTerm keyTerm) {
      return keyTerm == null || keyTerm.term() == null ? null
          : new TeacherKeyTerm(keyTerm.term(), keyTerm.synonyms());
    }
  }

  // Rúbrica predefinida de la que salió grading_instructions (D5).
  /** @param id identificador de la rúbrica predefinida
   * @param version versión de la rúbrica predefinida */
  public record RubricRef(
      @JsonProperty("id") String id,
      @JsonProperty("version") Integer version) {
    /** @return la referencia para el caso de uso */
    OpenAnswerCorrectionCommand.RubricRef toCommand() {
      return new OpenAnswerCorrectionCommand.RubricRef(id, version);
    }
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

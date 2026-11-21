package ar.edu.utn.frc.tup.piv.llm.application.service.openanswer;

import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.AnswerOrigin;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.CoverageTolerance;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.GradingCriteria;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.GradingPenalties;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.GradingPenalty;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.InvalidCorrectionRequestException;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.TeacherKeyTerm;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Valida el pedido de corrección antes de reservar la clave de idempotencia:
 * un pedido rechazado no la consume. Junta todos los motivos y nunca repite
 * el texto recibido.
 */
final class CorrectionCommandValidator {

  /** Largo máximo del enunciado. */
  static final int STATEMENT_MAX_CHARS = 2000;

  /** Largo máximo de la respuesta del alumno. */
  static final int ANSWER_MAX_CHARS = 5000;

  /** Largo máximo de la respuesta modelo. */
  static final int REFERENCE_MAX_CHARS = 2000;
  /** Largo máximo de la rúbrica o instrucción del docente, en code points,
   * como Tema 04 (registro 2026-10-31, R2). */
  static final int GRADING_INSTRUCTIONS_MAX_CHARS = 4000;
  /** Largo máximo de la aclaración del docente, en code points, después
   * de recortar los espacios (re-análisis, 2026-11-09). */
  static final int TEACHER_CONTEXT_MAX_CHARS = 1000;
  /** Largo máximo del id de una rúbrica predefinida. */
  static final int RUBRIC_ID_MAX_CHARS = 100;

  private CorrectionCommandValidator() { }

  /** Valida el pedido y arma lo que necesita la corrección.
   * @param command pedido tal como llega
   * @param defaults umbrales por defecto del curso
   * @return el pedido válido
   * @throws InvalidCorrectionRequestException con cada motivo de rechazo */
  static ValidCorrection validate(OpenAnswerCorrectionCommand command, CoverageTolerance defaults) {
    List<String> violations = new ArrayList<>();
    requireText(command.questionStatement(), "question_statement", STATEMENT_MAX_CHARS, violations);
    requireText(command.studentAnswer(), "student_answer", ANSWER_MAX_CHARS, violations);
    if (command.referenceAnswer() != null
        && command.referenceAnswer().length() > REFERENCE_MAX_CHARS) {
      violations.add("reference_answer supera los " + REFERENCE_MAX_CHARS + " caracteres");
    }
    if (command.gradingInstructions() != null
        && command.gradingInstructions().codePointCount(0, command.gradingInstructions().length())
            > GRADING_INSTRUCTIONS_MAX_CHARS) {
      violations.add("grading_instructions supera los " + GRADING_INSTRUCTIONS_MAX_CHARS + " caracteres");
    }
    rubricRef(command.rubricRef(), command.gradingInstructions(), violations);
    // Registro 2026-10-31: criterios opcionales, con las mismas reglas que Tema 04.
    if (command.criteria() != null) {
      violations.addAll(GradingCriteria.problems(command.criteria(), command.gradingInstructions()));
    }
    // Registro 2026-11-12: penalizaciones opcionales; vacía equivale a no mandarlas.
    // Como los criterios, se validan aunque la IA esté apagada.
    List<GradingPenalty> penalties = command.penalties() == null || command.penalties().isEmpty()
        ? null : command.penalties();
    if (penalties != null) {
      violations.addAll(GradingPenalties.problems(penalties, command.criteria(), command.gradingInstructions()));
    }
    // Solo sirve al camino con IA: con la IA apagada se ignora, sin validarla.
    String teacherContext = command.aiRequested() ? teacherContext(command.teacherContext(), violations) : null;
    Optional<AnswerOrigin> origin = origin(command.origin(), violations);
    CoverageTolerance tolerance = tolerance(command.tolerance(), defaults, violations);
    List<TeacherKeyTerm> keyTerms = TeacherInputsValidator.keyTerms(command.keyTerms(), violations);
    if (!violations.isEmpty()) {
      throw new InvalidCorrectionRequestException(violations);
    }
    return new ValidCorrection(
        command.questionStatement(),
        command.studentAnswer(),
        command.referenceAnswer(),
        origin,
        tolerance,
        blankToNull(command.gradingInstructions()),
        command.criteria() == null ? null : new GradingCriteria(command.criteria()),
        teacherContext,
        penalties == null ? null : new GradingPenalties(penalties),
        keyTerms);
  }

  // Recortada; en blanco equivale a no mandarla. El motivo nunca repite el texto.
  private static String teacherContext(String text, List<String> violations) {
    String trimmed = blankToNull(text) == null ? null : text.strip();
    if (trimmed != null && trimmed.codePointCount(0, trimmed.length()) > TEACHER_CONTEXT_MAX_CHARS) {
      violations.add(String.format("teacher_context supera los %d caracteres", TEACHER_CONTEXT_MAX_CHARS));
    }
    return trimmed;
  }

  // Solo informativa, pero si viene tiene que poder identificar la rúbrica y
  // traer su texto: sin él se evaluaría con la predefinida por defecto.
  private static void rubricRef(OpenAnswerCorrectionCommand.RubricRef ref, String gradingInstructions,
      List<String> violations) {
    if (ref == null) {
      return;
    }
    if (blankToNull(gradingInstructions) == null) {
      violations.add("rubric_ref necesita grading_instructions con el texto de la rúbrica");
    }
    boolean validId = ref.id() != null && !ref.id().isBlank() && ref.id().length() <= RUBRIC_ID_MAX_CHARS;
    if (!validId || ref.version() == null || ref.version() < 1) {
      violations.add("rubric_ref necesita un id de 1 a " + RUBRIC_ID_MAX_CHARS
          + " caracteres y una version desde 1");
    }
  }

  private static String blankToNull(String text) {
    return text == null || text.isBlank() ? null : text;
  }

  private static void requireText(String text, String field, int max, List<String> violations) {
    if (text == null || text.isBlank()) {
      violations.add(field + " es obligatorio");
    } else if (text.length() > max) {
      violations.add(field + " supera los " + max + " caracteres");
    }
  }

  private static Optional<AnswerOrigin> origin(
      OpenAnswerCorrectionCommand.Origin origin, List<String> violations) {
    if (origin == null) {
      return Optional.empty();
    }
    if (origin.generationRequestId() == null
        || origin.position() == null
        || origin.position() < AnswerOrigin.FIRST_POSITION) {
      violations.add("origin necesita generation_request_id y una position desde 1");
      return Optional.empty();
    }
    return Optional.of(new AnswerOrigin(origin.generationRequestId(), origin.position()));
  }

  private static CoverageTolerance tolerance(
      OpenAnswerCorrectionCommand.Tolerance override,
      CoverageTolerance defaults,
      List<String> violations) {
    if (override == null) {
      return defaults;
    }
    try {
      return new CoverageTolerance(
          valueOr(override.acceptCoverage(), defaults.acceptCoverage()),
          valueOr(override.rejectCoverage(), defaults.rejectCoverage()),
          override.maxEditDistance() == null
              ? defaults.maxEditDistance()
              : override.maxEditDistance());
    } catch (IllegalArgumentException exception) {
      violations.add("tolerance no es coherente: " + exception.getMessage());
      return defaults;
    }
  }

  private static double valueOr(Double value, double fallback) {
    return value == null ? fallback : value;
  }

  // Pedido ya validado, listo para corregir.
  // `//` y no Javadoc: PMD CommentSize topa el Javadoc en 6 líneas.
  // - questionStatement, studentAnswer: enunciado y respuesta del alumno.
  // - referenceAnswer: respuesta modelo, posiblemente null.
  // - origin: pregunta generada de origen, si la hay; tolerance: umbrales.
  // - gradingInstructions: rúbrica del docente (con criterios, instrucción
  //   general), o null para la predefinida.
  // - criteria: criterios con peso, o null si la rúbrica es un solo texto.
  // - teacherContext: aclaración del docente, recortada, o null.
  // - penalties: penalizaciones, o null si la pregunta no las tiene.
  // - keyTerms: términos del docente; vacía si no los mandó.
  record ValidCorrection(
      String questionStatement,
      String studentAnswer,
      String referenceAnswer,
      Optional<AnswerOrigin> origin,
      CoverageTolerance tolerance,
      String gradingInstructions,
      GradingCriteria criteria,
      String teacherContext,
      GradingPenalties penalties,
      List<TeacherKeyTerm> keyTerms) { }
}

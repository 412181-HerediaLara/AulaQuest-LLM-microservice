package ar.edu.utn.frc.tup.piv.llm.application.service.openanswer;

import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.AnswerOrigin;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.CoverageTolerance;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.InvalidCorrectionRequestException;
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
  /** Largo máximo de la rúbrica o instrucción del docente. */
  static final int GRADING_INSTRUCTIONS_MAX_CHARS = 4000;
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
        && command.gradingInstructions().length() > GRADING_INSTRUCTIONS_MAX_CHARS) {
      violations.add("grading_instructions supera los " + GRADING_INSTRUCTIONS_MAX_CHARS + " caracteres");
    }
    rubricRef(command.rubricRef(), command.gradingInstructions(), violations);
    Optional<AnswerOrigin> origin = origin(command.origin(), violations);
    CoverageTolerance tolerance = tolerance(command.tolerance(), defaults, violations);
    if (!violations.isEmpty()) {
      throw new InvalidCorrectionRequestException(violations);
    }
    return new ValidCorrection(
        command.questionStatement(),
        command.studentAnswer(),
        command.referenceAnswer(),
        origin,
        tolerance,
        blankToNull(command.gradingInstructions()));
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
  /** @param questionStatement enunciado
   * @param studentAnswer respuesta del alumno
   * @param referenceAnswer respuesta modelo, posiblemente null
   * @param origin pregunta generada de origen, si la hay
   * @param tolerance umbrales a aplicar
   * @param gradingInstructions rúbrica del docente, o null para la predefinida */
  record ValidCorrection(
      String questionStatement,
      String studentAnswer,
      String referenceAnswer,
      Optional<AnswerOrigin> origin,
      CoverageTolerance tolerance,
      String gradingInstructions) { }
}

package ar.edu.utn.frc.tup.piv.llm.domain.generator;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

// Pregunta individual dentro de un borrador en revisión docente.
public record ReviewedQuestion(
    UUID id,
    int position,
    QuestionType type,
    Difficulty difficulty,
    String statement,
    QuestionAnswer answer,
    ReviewStatus reviewStatus,
    boolean edited,
    int regenerationsUsed,
    List<String> failureReasons,
    SourceFragment source) {

  /** Posición mínima válida en un borrador. */
  private static final int MIN_POSITION = 1;

  /**
   * Validación defensiva de invariantes de la pregunta.
   */
  public ReviewedQuestion {
    Objects.requireNonNull(id, "El id no puede ser nulo");
    Objects.requireNonNull(type, "El tipo no puede ser nulo");
    Objects.requireNonNull(difficulty, "La dificultad no puede ser nula");
    Objects.requireNonNull(reviewStatus, "El estado no puede ser nulo");
    Objects.requireNonNull(source, "La fuente no puede ser nula");
    if (position < MIN_POSITION) {
      throw new IllegalArgumentException("La posición debe ser >= 1: " + position);
    }
    if (regenerationsUsed < 0
        || regenerationsUsed > RegenerationLimit.MAX_REGENERATIONS) {
      throw new IllegalArgumentException(
          "Regeneraciones fuera de rango: " + regenerationsUsed);
    }
    if (reviewStatus == ReviewStatus.APPROVED && statement == null) {
      throw new IllegalArgumentException(
          "Una pregunta con fallo no puede marcarse como APPROVED");
    }
    failureReasons = copyOrEmpty(failureReasons);
  }

  private static List<String> copyOrEmpty(List<String> list) {
    return list == null ? List.of() : List.copyOf(list);
  }

  /**
   * Indica si la pregunta falló en su generación por parte del modelo.
   *
   * @return true si el enunciado o la respuesta son nulos
   */
  public boolean failed() {
    return statement == null || answer == null;
  }

  /**
   * Retorna la cantidad de regeneraciones restantes disponibles.
   *
   * @return regeneraciones restantes (entre 0 y 3)
   */
  public int regenerationsLeft() {
    return RegenerationLimit.MAX_REGENERATIONS - regenerationsUsed;
  }

  /**
   * Actualiza el estado de revisión de la pregunta.
   *
   * @param newStatus nuevo estado de revisión
   * @return nueva ReviewedQuestion con el estado actualizado
   */
  public ReviewedQuestion withStatus(ReviewStatus newStatus) {
    Objects.requireNonNull(newStatus, "El nuevo estado no puede ser nulo");
    if (newStatus == ReviewStatus.APPROVED && failed()) {
      throw new IllegalArgumentException(
          "No se puede aprobar una pregunta que falló en su generación");
    }
    return new ReviewedQuestion(
        id,
        position,
        type,
        difficulty,
        statement,
        answer,
        newStatus,
        edited,
        regenerationsUsed,
        failureReasons,
        source);
  }

  /**
   * Aplica una edición manual al contenido de la pregunta.
   * La pregunta vuelve automáticamente a estado PENDING (D13).
   *
   * @param edit nueva formulación de la pregunta
   * @return nueva ReviewedQuestion editada
   */
  public ReviewedQuestion withEdit(QuestionEdit edit) {
    Objects.requireNonNull(edit, "La edición no puede ser nula");
    if (edit.answer().type() != type) {
      throw new IllegalArgumentException(
          "Tipo de respuesta (" + edit.answer().type() + ") no coincide con " + type);
    }
    return new ReviewedQuestion(
        id,
        position,
        type,
        difficulty,
        edit.statement(),
        edit.answer(),
        ReviewStatus.PENDING,
        true,
        regenerationsUsed,
        List.of(),
        source);
  }

  /**
   * Actualiza la pregunta tras una regeneración exitosa.
   *
   * @param newQuestion nueva pregunta generada
   * @param newRegenerationsUsed nuevo conteo de regeneraciones consumidas
   * @return nueva ReviewedQuestion regenerada
   */
  public ReviewedQuestion withRegeneration(
      GeneratedQuestion newQuestion, int newRegenerationsUsed) {
    Objects.requireNonNull(newQuestion, "La pregunta no puede ser nula");
    return new ReviewedQuestion(
        id,
        position,
        type,
        difficulty,
        newQuestion.statement(),
        newQuestion.answer(),
        ReviewStatus.PENDING,
        false,
        newRegenerationsUsed,
        List.of(),
        source);
  }

  /**
   * Registra un fallo en la regeneración (D7: consume intento, preserva contenido).
   *
   * @param reasons motivos de rechazo del intento fallido
   * @param newRegenerationsUsed nuevo conteo de regeneraciones consumidas
   * @return nueva ReviewedQuestion con el contador incrementado
   */
  public ReviewedQuestion withFailedRegeneration(
      List<String> reasons, int newRegenerationsUsed) {
    return new ReviewedQuestion(
        id,
        position,
        type,
        difficulty,
        statement,
        answer,
        reviewStatus,
        edited,
        newRegenerationsUsed,
        reasons,
        source);
  }
}

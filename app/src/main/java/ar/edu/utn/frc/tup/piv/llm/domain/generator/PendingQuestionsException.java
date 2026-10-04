package ar.edu.utn.frc.tup.piv.llm.domain.generator;

import java.util.List;
import java.util.UUID;

/**
 * Lanzada al intentar aprobar un borrador con preguntas pendientes.
 */
public class PendingQuestionsException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  /** Identificadores de preguntas pendientes. */
  private final List<UUID> questionIds;

  /**
   * Crea la excepción indicando los identificadores de preguntas.
   *
   * @param pendingParam lista de identificadores pendientes
   */
  public PendingQuestionsException(List<UUID> pendingParam) {
    super("No se puede aprobar el borrador con preguntas pendientes");
    this.questionIds = pendingParam == null ? List.of() : List.copyOf(pendingParam);
  }

  /**
   * Retorna los identificadores de preguntas pendientes.
   *
   * @return identificadores pendientes
   */
  public List<UUID> pendingQuestionIds() {
    return questionIds;
  }
}

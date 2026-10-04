package ar.edu.utn.frc.tup.piv.llm.domain.generator;

import java.util.List;
import java.util.UUID;

/**
 * Lanzada al aprobar un borrador con fuentes retiradas del curso.
 */
public class RetiredSourcesException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  /** Identificadores de preguntas afectadas. */
  private final List<UUID> sourceAffectedIds;

  /**
   * Crea la excepción indicando las preguntas afectadas.
   *
   * @param affectedParam lista de identificadores afectados
   */
  public RetiredSourcesException(List<UUID> affectedParam) {
    super("El borrador contiene preguntas basadas en fuentes retiradas");
    this.sourceAffectedIds = affectedParam == null ? List.of() : List.copyOf(affectedParam);
  }

  /**
   * Retorna los identificadores de preguntas afectadas.
   *
   * @return identificadores afectados
   */
  public List<UUID> affectedQuestionIds() {
    return sourceAffectedIds;
  }
}

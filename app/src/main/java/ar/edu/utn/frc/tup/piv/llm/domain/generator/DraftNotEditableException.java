package ar.edu.utn.frc.tup.piv.llm.domain.generator;

/**
 * Lanzada al intentar modificar un borrador ya aprobado e inmutable.
 */
public class DraftNotEditableException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  /**
   * Crea la excepción con un mensaje descriptivo.
   *
   * @param message explicación del motivo
   */
  public DraftNotEditableException(String message) {
    super(message);
  }
}

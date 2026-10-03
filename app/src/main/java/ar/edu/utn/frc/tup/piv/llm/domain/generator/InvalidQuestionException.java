package ar.edu.utn.frc.tup.piv.llm.domain.generator;

import java.util.List;

/** La respuesta del modelo incumple el esquema; sus errores guían la regeneración. */
public final class InvalidQuestionException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  /** Errores de esquema encontrados. */
  private final transient List<String> errorList;

  /** @param errors errores de esquema, al menos uno */
  public InvalidQuestionException(List<String> errors) {
    super(String.join("; ", errors));
    this.errorList = List.copyOf(errors);
  }

  /**
   * Crea la excepción conservando la causa técnica.
   *
   * @param errors errores de esquema, al menos uno
   * @param cause causa original, por ejemplo un JSON mal formado
   */
  public InvalidQuestionException(List<String> errors, Throwable cause) {
    super(String.join("; ", errors), cause);
    this.errorList = List.copyOf(errors);
  }

  /** @return errores de esquema encontrados */
  public List<String> errors() {
    return errorList;
  }
}

package ar.edu.utn.frc.tup.piv.llm.domain.inference;

/** El esquema pedido usa algo fuera del subconjunto propio. */
public class UnsupportedSchemaException extends IllegalArgumentException {
  private static final long serialVersionUID = 1L;

  /** Ruta del esquema que no se soporta. */
  private final String schemaPointer;

  /** @param pointerParam JSON pointer dentro del esquema
   * @param message qué no se soporta */
  public UnsupportedSchemaException(String pointerParam, String message) {
    this(pointerParam, message, null);
  }

  /** @param pointerParam JSON pointer dentro del esquema
   * @param message qué no se soporta
   * @param cause error original, o {@code null} */
  public UnsupportedSchemaException(String pointerParam, String message, Throwable cause) {
    super(message + (pointerParam.isEmpty() ? "" : " at " + pointerParam), cause);
    this.schemaPointer = pointerParam;
  }

  /** @return ruta del esquema que no se soporta */
  public String pointer() {
    return schemaPointer;
  }
}

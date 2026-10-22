package ar.edu.utn.frc.tup.piv.llm.domain.inference;

/** El esquema pedido usa algo fuera del subconjunto propio. */
public class UnsupportedSchemaException extends IllegalArgumentException {
  private static final long serialVersionUID = 1L;

  /** Ruta del esquema que no se soporta. */
  private final String schemaPointer;

  /** @param pointerParam JSON pointer dentro del esquema
   * @param message qué no se soporta */
  public UnsupportedSchemaException(String pointerParam, String message) {
    super(message + (pointerParam.isEmpty() ? "" : " at " + pointerParam));
    this.schemaPointer = pointerParam;
  }

  /** @return ruta del esquema que no se soporta */
  public String pointer() {
    return schemaPointer;
  }
}

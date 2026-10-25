package ar.edu.utn.frc.tup.piv.llm.provider.spi;

/** Salida estructurada que el modelo debe respetar al generar.
 * @param name nombre del esquema para los proveedores que lo piden
 * @param jsonSchema esquema JSON como texto, en el subconjunto propio */
public record ResponseFormat(String name, String jsonSchema) {
  /** Exige un nombre y un esquema no vacíos. */
  public ResponseFormat {
    if (name == null || name.isBlank()) {
      throw new IllegalArgumentException("name es obligatorio");
    }
    if (jsonSchema == null || jsonSchema.isBlank()) {
      throw new IllegalArgumentException("jsonSchema es obligatorio");
    }
  }
}

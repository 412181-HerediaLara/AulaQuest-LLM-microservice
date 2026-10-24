package ar.edu.utn.frc.tup.piv.llm.domain.rag;

/** Un problema de estructura detectado en un repositorio.
 * @param path ruta del archivo o carpeta afectada
 * @param code código estable para que Cursos lo traduzca
 * @param message mensaje accionable para el docente */
public record StructureIssue(String path, String code, String message) {

  /** Constructor defensivo: código y mensaje son obligatorios.
   * @param pathParam ruta afectada
   * @param codeParam código estable
   * @param messageParam mensaje accionable */
  public StructureIssue {
    if (code == null || code.isBlank() || message == null || message.isBlank()) {
      throw new IllegalArgumentException("El código y el mensaje del problema son obligatorios");
    }
  }
}

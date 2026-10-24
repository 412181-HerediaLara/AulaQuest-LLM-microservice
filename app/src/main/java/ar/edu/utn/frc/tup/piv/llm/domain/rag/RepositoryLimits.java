package ar.edu.utn.frc.tup.piv.llm.domain.rag;

/** Límites de una ingesta desde repositorio, para no descargar ni indexar un
 * repositorio arbitrariamente grande.
 * @param maxFiles cantidad máxima de archivos indexables
 * @param maxTextBytes bytes máximos de texto extraído por material
 * @param maxFileBytes bytes máximos por archivo
 * @param maxDepth profundidad máxima de directorios */
public record RepositoryLimits(int maxFiles, long maxTextBytes, long maxFileBytes, int maxDepth) {

  /** Valores por defecto del origen repositorio. */
  public static final RepositoryLimits DEFAULTS =
      new RepositoryLimits(200, 10L * 1024 * 1024, 5L * 1024 * 1024, 10);

  /** Constructor defensivo: todos los límites deben ser positivos.
   * @param maxFilesParam cantidad máxima de archivos
   * @param maxTextBytesParam bytes máximos de texto
   * @param maxFileBytesParam bytes máximos por archivo
   * @param maxDepthParam profundidad máxima */
  public RepositoryLimits {
    if (maxFiles < 1 || maxTextBytes < 1 || maxFileBytes < 1 || maxDepth < 1) {
      throw new IllegalArgumentException("Los límites del repositorio deben ser positivos");
    }
  }
}

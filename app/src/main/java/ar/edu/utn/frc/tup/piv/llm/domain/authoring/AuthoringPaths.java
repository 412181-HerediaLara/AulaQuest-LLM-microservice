package ar.edu.utn.frc.tup.piv.llm.domain.authoring;

/** Reglas de rutas del repositorio para autoría: relativas, normalizadas y sin
 * {@code .git}. No reutiliza el layout del editor porque este flujo acepta
 * cualquier archivo del repo salvo metadatos de Git. */
public final class AuthoringPaths {
  /** Segmento prohibido en cualquier posición. */
  private static final String GIT_SEGMENT = ".git";
  /** Separador de segmentos del contrato. */
  private static final String SEPARATOR = "/";
  /** Prefijo de una ruta absoluta de Windows. */
  private static final String WINDOWS_ABSOLUTE = "^[A-Za-z]:.*";

  private AuthoringPaths() {
    // Clase utilitaria.
  }

  /**
   * @param path ruta recibida
   * @return si la ruta es relativa, normalizada y no toca {@code .git}
   */
  public static boolean isSafe(String path) {
    if (path == null || path.isBlank() || path.indexOf('\\') >= 0
        || path.startsWith(SEPARATOR) || path.matches(WINDOWS_ABSOLUTE)) {
      return false;
    }
    if (path.endsWith(SEPARATOR) || path.contains("//")) {
      return false;
    }
    for (String segment : path.split(SEPARATOR, -1)) {
      if (segment.isEmpty() || ".".equals(segment) || "..".equals(segment)
          || GIT_SEGMENT.equals(segment)) {
        return false;
      }
    }
    return true;
  }
}

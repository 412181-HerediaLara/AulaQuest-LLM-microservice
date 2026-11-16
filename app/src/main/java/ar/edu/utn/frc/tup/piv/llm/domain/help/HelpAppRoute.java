package ar.edu.utn.frc.tup.piv.llm.domain.help;

import java.util.regex.Pattern;

/**
 * Ruta de una pantalla de la app (no una URL): empieza con «/», solo
 * caracteres seguros, sin «//» ni segmentos «..».
 *
 * @param value ruta validada
 */
public record HelpAppRoute(String value) {

  /** Segmento que sube de directorio. */
  private static final String PARENT = "..";

  /** Largo máximo (igual que la columna). */
  public static final int MAX_LENGTH = 200;

  /** Patrón permitido (igual que el CHECK de SQL). */
  private static final Pattern ALLOWED = Pattern.compile("^/[A-Za-z0-9._~/-]*$");

  /** Valida la ruta. */
  public HelpAppRoute {
    if (value == null || value.length() > MAX_LENGTH || !ALLOWED.matcher(value).matches()
        || value.contains("//") || hasParentSegment(value)) {
      throw new HelpInvalidRouteException("route debe ser una ruta de la app (ej. /admin/alerts)");
    }
  }

  private static boolean hasParentSegment(String path) {
    for (String segment : path.split("/", -1)) {
      if (PARENT.equals(segment)) {
        return true;
      }
    }
    return false;
  }
}

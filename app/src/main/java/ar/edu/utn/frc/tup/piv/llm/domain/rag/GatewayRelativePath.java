package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.net.URI;
import java.util.List;
import java.util.Locale;

/** Regla de las rutas internas del Gateway: relativas y sin ambigüedades.
 * Rechaza esquema, authority, {@code //host}, barras invertidas, {@code ;}
 * (Tomcat lo descarta antes de normalizar), escapes {@code %2e}, {@code %2f} y
 * {@code %5c} sin decodificar, y segmentos {@code ..}. */
final class GatewayRelativePath {

  /** Prefijo de una ruta relativa al host (equivale a una authority vacía). */
  private static final String AUTHORITY_PREFIX = "//";

  /** Separador de segmentos de ruta. */
  private static final String SLASH = "/";

  /** Segmento de ruta que permitiría salir del prefijo del Gateway. */
  private static final String PARENT_SEGMENT = "..";

  /** Escapes que el Gateway decodificaría como punto, barra o antidiagonal. */
  private static final List<String> FORBIDDEN_PATH_ESCAPES = List.of("%2e", "%2f", "%5c");

  private GatewayRelativePath() {
    // Clase de reglas: no instanciable.
  }

  /** @param path ruta recibida en el evento de Kafka
   * @return la misma ruta, ya verificada
   * @throws IllegalArgumentException si no es una ruta relativa estricta */
  static String require(String path) {
    if (path == null || path.isBlank()) {
      throw OutboundUrlGuard.reject("la ruta está vacía");
    }
    String candidate = path.trim();
    if (!candidate.startsWith(SLASH)) {
      throw OutboundUrlGuard.reject("solo se admiten rutas relativas que empiezan con /");
    }
    if (candidate.startsWith(AUTHORITY_PREFIX)) {
      throw OutboundUrlGuard.reject("una ruta con // se interpreta como host authority");
    }
    requireNoAmbiguousCharacters(candidate);
    URI uri = OutboundUrlGuard.parse(candidate);
    if (uri.isAbsolute() || uri.getAuthority() != null) {
      throw OutboundUrlGuard.reject("la ruta no puede traer esquema ni host");
    }
    requireNoParentSegment(uri.getRawPath());
    return candidate;
  }

  private static void requireNoAmbiguousCharacters(String candidate) {
    if (candidate.indexOf('\\') >= 0) {
      throw OutboundUrlGuard.reject("las barras invertidas pueden normalizarse a separador");
    }
    if (candidate.indexOf(';') >= 0) {
      throw OutboundUrlGuard.reject("el parámetro ; puede descartarse y ocultar un ..");
    }
    String lowerCased = candidate.toLowerCase(Locale.ROOT);
    if (FORBIDDEN_PATH_ESCAPES.stream().anyMatch(lowerCased::contains)) {
      throw OutboundUrlGuard.reject("la ruta no puede traer escapes de punto, barra o antidiagonal");
    }
  }

  private static void requireNoParentSegment(String rawPath) {
    if (rawPath == null || !rawPath.startsWith(SLASH)) {
      throw OutboundUrlGuard.reject("la ruta interna debe empezar con /");
    }
    if (List.of(rawPath.split(SLASH)).contains(PARENT_SEGMENT)) {
      throw OutboundUrlGuard.reject("la ruta no puede contener segmentos ..");
    }
  }
}

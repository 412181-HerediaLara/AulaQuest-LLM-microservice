package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.net.URI;
import java.util.List;
import java.util.Locale;

/** Exige que la ruta de un evento de Kafka sea relativa y estricta (HU 4477).
 * <p>Las rutas llegan desde Kafka y se piden contra el API Gateway con el token
 * M2M, así que una ruta absoluta o con traversal entregaría ese token a un host
 * ajeno o saldría del prefijo de Cursos. Vive aparte de {@link OutboundUrlGuard}
 * porque son dos entradas distintas: allí se valida una URL externa, aquí una ruta
 * interna que nunca debe construed como URL. */
final class GatewayPathGuard {

  /** Prefijo de una ruta relativa al host (equivale a una authority vacía). */
  private static final String AUTHORITY_PREFIX = "//";

  /** Separador de segmentos de ruta. */
  private static final String SLASH = "/";

  /** Segmento de ruta que permitiría salir del prefijo del Gateway. */
  private static final String PARENT_SEGMENT = "..";

  /** Escapes que el Gateway decodificaría como punto, barra o antidiagonal. El
   * {@code ;} va aparte porque no es un escape: es el separador de parámetros que
   * algunos servidores (Tomcat) descartan al parsear la ruta, y así
   * {@code /api/courses/..;/admin} vuelve a ser traversal después de la validación. */
  private static final List<String> FORBIDDEN_ESCAPES = List.of("%2e", "%2f", "%5c", ";");

  private GatewayPathGuard() {
    // Clase de reglas: no instanciable.
  }

  /** @param path ruta recibida en el evento de Kafka
   * @return la misma ruta, ya verificada
   * @throws IllegalArgumentException si no es una ruta relativa estricta */
  static String requireRelative(String path) {
    if (path == null || path.isBlank()) {
      throw OutboundUrlGuard.reject("la ruta está vacía", null);
    }
    String candidate = path.trim();
    if (!candidate.startsWith(SLASH)) {
      throw OutboundUrlGuard.reject("solo se admiten rutas relativas con /", null);
    }
    if (candidate.startsWith(AUTHORITY_PREFIX)) {
      throw OutboundUrlGuard.reject("una ruta con // se lee como host authority", null);
    }
    if (candidate.indexOf('\\') >= 0) {
      throw OutboundUrlGuard.reject("las barras invertidas pueden normalizarse", null);
    }
    rejectForbiddenEscapes(candidate);
    URI uri = parse(candidate);
    if (uri.getScheme() != null || uri.getAuthority() != null) {
      throw OutboundUrlGuard.reject("la ruta no puede traer esquema ni host", null);
    }
    String rawPath = uri.getRawPath();
    if (rawPath == null || !rawPath.startsWith(SLASH)) {
      throw OutboundUrlGuard.reject("la ruta interna debe empezar con /", null);
    }
    rejectParentSegments(rawPath);
    return candidate;
  }

  private static void rejectForbiddenEscapes(String candidate) {
    String lowerCased = candidate.toLowerCase(Locale.ROOT);
    for (String escape : FORBIDDEN_ESCAPES) {
      if (lowerCased.contains(escape)) {
        throw OutboundUrlGuard.reject("la ruta no puede traer escapes de punto ni barra", null);
      }
    }
  }

  private static void rejectParentSegments(String rawPath) {
    for (String segment : rawPath.split(SLASH)) {
      if (PARENT_SEGMENT.equals(segment)) {
        throw OutboundUrlGuard.reject("la ruta no puede contener segmentos ..", null);
      }
    }
  }

  private static URI parse(String candidate) {
    try {
      return new URI(candidate);
    } catch (java.net.URISyntaxException malformedPath) {
      throw OutboundUrlGuard.reject("no es una URI válida", malformedPath);
    }
  }
}

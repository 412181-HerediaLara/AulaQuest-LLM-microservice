package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Extrae el id de video de una URL de YouTube (contrato v1.5.0,
 * {@code source_type=VIDEO}). Admite {@code watch?v=}, {@code youtu.be/},
 * {@code /shorts/}, {@code /embed/}, {@code /live/} y el id pelado.
 * La validación del host la hace {@code CourseMaterialListener}; acá solo
 * se aísla la identidad del video. Pura y sin Spring. */
public final class YouTubeVideoId {

  /** Id válido de YouTube: exactamente 11 caracteres url-safe. */
  private static final Pattern VIDEO_ID = Pattern.compile("^[A-Za-z0-9_-]{11}$");

  /** Ruta de un formato conocido seguida del id ({@code /shorts/<id>}). */
  private static final Pattern PATH_PREFIX = Pattern.compile("^/(?:shorts|embed|live)/([^/?#]+)");

  /** Hosts donde la ruta es directamente el id ({@code youtu.be/<id>}). */
  private static final Set<String> SHORT_HOSTS = Set.of("youtu.be", "www.youtu.be", "m.youtu.be");

  private YouTubeVideoId() {
    // Clase de reglas: no instanciable.
  }

  /** @param rawUrl URL declarada para un VIDEO
   * @return el id de 11 caracteres
   * @throws IllegalArgumentException si la URL no trae un id válido */
  public static String parse(String rawUrl) {
    String id = bareId(rawUrl);
    if (id == null) {
      URI uri = toUri(rawUrl);
      id = fromQuery(uri);
      if (id == null) {
        id = fromPath(uri);
      }
    }
    if (id == null || !VIDEO_ID.matcher(id).matches()) {
      throw new IllegalArgumentException("La URL de VIDEO no expone un id de YouTube válido");
    }
    return id;
  }

  /** @param rawUrl texto recibido
   * @return el id si el texto es un id pelado, o {@code null} */
  private static String bareId(String rawUrl) {
    String trimmed = rawUrl == null ? "" : rawUrl.trim();
    return VIDEO_ID.matcher(trimmed).matches() ? trimmed : null;
  }

  /** @param rawUrl URL a parsear
   * @return la URI, o lanza si es inválida */
  private static URI toUri(String rawUrl) {
    try {
      return new URI(rawUrl);
    } catch (URISyntaxException malformed) {
      throw new IllegalArgumentException("La URL de VIDEO no es válida", malformed);
    }
  }

  /** @param uri URL del video
   * @return el valor decodificado del parámetro {@code v}, o {@code null} */
  private static String fromQuery(URI uri) {
    String query = uri.getQuery();
    if (query == null) {
      return null;
    }
    for (String pair : query.split("&")) {
      if (pair.startsWith("v=")) {
        return URLDecoder.decode(pair.substring(2), StandardCharsets.UTF_8);
      }
    }
    return null;
  }

  /** Solo {@code youtu.be/<id>} admite la ruta como id; en el resto de los hosts
   * hace falta {@code v=} o un prefijo conocido, para no tomar cualquier ruta de
   * 11 caracteres como identidad.
   * @param uri URL del video
   * @return el id de la ruta ({@code youtu.be/<id>}, {@code /shorts/<id>}), o
   *     {@code null} */
  private static String fromPath(URI uri) {
    String path = uri.getPath() == null ? "" : uri.getPath();
    Matcher prefixed = PATH_PREFIX.matcher(path);
    if (prefixed.find()) {
      return prefixed.group(1);
    }
    String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
    if (!SHORT_HOSTS.contains(host)) {
      return null;
    }
    String trimmed = path.startsWith("/") ? path.substring(1) : path;
    return trimmed.isBlank() || trimmed.contains("/") ? null : trimmed;
  }
}

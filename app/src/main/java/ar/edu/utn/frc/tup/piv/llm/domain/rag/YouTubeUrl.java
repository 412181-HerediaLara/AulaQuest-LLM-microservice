package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import java.util.Set;

/** Hosts de YouTube admitidos para un VIDEO (IMP-09, contrato v1.4.0). Es el
 * único proveedor de subtítulos que llm-service sabe leer, así que el consumidor
 * rechaza temprano cualquier otro host en vez de fallar recién en la extracción.
 * Pura y sin Spring. */
public final class YouTubeUrl {

  /** Hosts exactos admitidos. */
  private static final Set<String> HOSTS =
      Set.of("youtube.com", "www.youtube.com", "m.youtube.com", "youtu.be", "www.youtu.be");

  /** Sufijo de los subdominios de YouTube admitidos ({@code *.youtube.com}). */
  private static final String HOST_SUFFIX = ".youtube.com";

  private YouTubeUrl() { }

  /** @param rawUrl URL declarada para un VIDEO
   * @return {@code true} si es absoluta, {@code http}/{@code https} y su host es
   *     YouTube (o un subdominio suyo) */
  public static boolean isSupported(String rawUrl) {
    URI uri;
    try {
      uri = new URI(rawUrl);
    } catch (URISyntaxException notAUri) {
      return false;
    }
    String scheme = uri.getScheme();
    if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) {
      return false;
    }
    String host = uri.getHost();
    if (host == null || host.isBlank()) {
      return false;
    }
    String normalized = host.toLowerCase(Locale.ROOT);
    return HOSTS.contains(normalized) || normalized.endsWith(HOST_SUFFIX);
  }
}

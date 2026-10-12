package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.net.URI;
import java.util.Collection;
import java.util.Locale;

/** Allowlist de hosts del almacenamiento compartido para leer el material por
 * URL prefirmada (HU #3964 / T18). Un destino de la allowlist se admite aunque
 * no resuelva a una IP pública; el resto cae bajo {@link OutboundUrlGuard}. */
public final class OutboundAllowlist {

  private OutboundAllowlist() {
    // Clase de reglas: no instanciable.
  }

  /** @param url URL a validar
   * @param allowedHosts allowlist de {@code host} o {@code host:puerto}. Una
   *     entrada {@code host} sin puerto admite cualquier puerto de ese host.
   * @return la URL normalizada
   * @throws IllegalArgumentException si el destino no es admisible */
  public static URI require(String url, Collection<String> allowedHosts) {
    URI uri = OutboundUrlGuard.requireHttpShape(url);
    if (isAllowlisted(uri, allowedHosts)) {
      return uri;
    }
    return OutboundUrlGuard.requirePublicHttpUrl(url);
  }

  private static boolean isAllowlisted(URI uri, Collection<String> allowedHosts) {
    if (allowedHosts == null || allowedHosts.isEmpty()) {
      return false;
    }
    String host = uri.getHost().toLowerCase(Locale.ROOT);
    String hostPort = uri.getPort() < 0 ? host : host + ":" + uri.getPort();
    for (String entry : allowedHosts) {
      if (entry == null) {
        continue;
      }
      String candidate = entry.trim().toLowerCase(Locale.ROOT);
      if (!candidate.isEmpty() && (candidate.equals(host) || candidate.equals(hostPort))) {
        return true;
      }
    }
    return false;
  }
}

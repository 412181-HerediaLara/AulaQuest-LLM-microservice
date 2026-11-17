package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.util.Locale;

/** Valida el destino de una petición HTTP saliente antes de emitirla.
 * {@link #requireGatewayRelativePath(String)} evita que una URL absoluta del
 * evento de Kafka lleve el token M2M a un host ajeno;
 * {@link #requirePublicHttpUrl(String)} evita el SSRF hacia redes internas y
 * debe invocarse antes de cada salto de redirect. Regla pura de JDK: lanza
 * {@link IllegalArgumentException} y cada call site la traduce a su dominio. */
public final class OutboundUrlGuard {

  /** Máximo de redirects que se siguen antes de cortar la cadena. */
  public static final int MAX_REDIRECTS = 5;

  /** Política de destinos permitidos en una petición HTTP saliente. */
  public enum DestinationPolicy {
    /** Solo direcciones públicas. Es la política de producción. */
    PUBLIC_ONLY,

    /** Cualquier dirección resoluble. Reservado a tests con servidor local. */
    ANY
  }

  /** Esquema de red admitido para destinos externos. */
  private static final String HTTP = "http";

  /** Segundo esquema de red admitido para destinos externos. */
  private static final String HTTPS = "https";

  /** Status de redirección permanente (301). */
  private static final int MOVED_PERMANENTLY = 301;

  /** Status de redirección temporal (302). */
  private static final int FOUND = 302;

  /** Status de "ver otro recurso" (303). */
  private static final int SEE_OTHER = 303;

  /** Status de redirección temporal que preserva el método (307). */
  private static final int TEMPORARY_REDIRECT = 307;

  /** Status de redirección permanente que preserva el método (308). */
  private static final int PERMANENT_REDIRECT = 308;

  private OutboundUrlGuard() {
    // Clase de reglas: no instanciable.
  }

  /** Exige que el destino sea una ruta interna del Gateway.
   * @param path ruta recibida en el evento de Kafka
   * @return la misma ruta, ya verificada
   * @throws IllegalArgumentException si no es una ruta relativa estricta */
  public static String requireGatewayRelativePath(String path) {
    return GatewayRelativePath.require(path);
  }

  /** Exige una URL http/https cuyo host resuelva solo a IP públicas.
   * <b>Riesgo aceptado:</b> el cliente resuelve de nuevo al conectar (DNS
   * rebinding); se mitiga revalidando cada salto de redirect.
   * @param url URL a validar, incluida la de cada salto de redirect
   * @return la URL normalizada
   * @throws IllegalArgumentException si el destino no es una URL pública */
  public static URI requirePublicHttpUrl(String url) {
    return requirePublicHttpUrl(url, DestinationPolicy.PUBLIC_ONLY);
  }

  /** Igual que {@link #requirePublicHttpUrl(String)} con la política indicada.
   *
   * @param url URL a validar, incluida la de cada salto de redirect
   * @param policy destinos admitidos
   * @return la URL normalizada
   * @throws IllegalArgumentException si el destino no es una URL admisible */
  public static URI requirePublicHttpUrl(String url, DestinationPolicy policy) {
    URI uri = requireHttpShape(url);
    requireResolvableHost(uri.getHost(), policy);
    return uri;
  }

  /** Valida la forma de una URL saliente: absoluta, esquema http/https y con
   * host. Compartida con la allowlist de almacenamiento ({@code OutboundAllowlist}).
   * @param url URL a validar
   * @return la URI ya parseada
   * @throws IllegalArgumentException si no es una URL http/https con host */
  static URI requireHttpShape(String url) {
    URI uri = parse(url == null ? "" : url.trim());
    if (!uri.isAbsolute()) {
      throw reject("se requiere una URL absoluta con esquema");
    }
    String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
    if (!HTTP.equals(scheme) && !HTTPS.equals(scheme)) {
      throw reject("solo se admiten los esquemas http y https");
    }
    String host = uri.getHost();
    if (host == null || host.isBlank()) {
      throw reject("la URL no trae un host válido");
    }
    return uri;
  }

  /** Resuelve el {@code Location} de un redirect contra la URL actual.
   * @param currentUrl URL de la petición que devolvió el redirect
   * @param location valor crudo del header {@code Location}
   * @return la URL absoluta del siguiente salto
   * @throws IllegalArgumentException si el {@code Location} no se puede resolver */
  public static String resolveNextHop(String currentUrl, String location) {
    try {
      return URI.create(currentUrl).resolve(location).toString();
    } catch (IllegalArgumentException malformedLocation) {
      throw reject("el Location del redirect no es resoluble", malformedLocation);
    }
  }

  /** Indica si la respuesta pide seguir a otro destino.
   *
   * @param status status HTTP observado
   * @return {@code true} si la respuesta es un 3xx con location a seguir */
  public static boolean isRedirect(int status) {
    return status == MOVED_PERMANENTLY
        || status == FOUND
        || status == SEE_OTHER
        || status == TEMPORARY_REDIRECT
        || status == PERMANENT_REDIRECT;
  }

  private static void requireResolvableHost(String host, DestinationPolicy policy) {
    InetAddress[] addresses;
    try {
      addresses = InetAddress.getAllByName(host);
    } catch (UnknownHostException dnsFailure) {
      throw reject("el host no resuelve a ninguna dirección", dnsFailure);
    }
    if (policy == DestinationPolicy.ANY) {
      return;
    }
    for (InetAddress address : addresses) {
      if (NonPublicAddress.matches(address)) {
        throw reject("el host apunta a un destino no público");
      }
    }
  }

  /** @param address dirección ya resuelta
   * @return si no es pública (loopback, privada, link-local, metadatos...) */
  public static boolean isNonPublic(InetAddress address) {
    return NonPublicAddress.matches(address);
  }

  static URI parse(String candidate) {
    try {
      return new URI(candidate);
    } catch (URISyntaxException malformedUrl) {
      throw reject("no es una URI válida", malformedUrl);
    }
  }

  static IllegalArgumentException reject(String reason) {
    return reject(reason, null);
  }

  static IllegalArgumentException reject(String reason, Throwable cause) {
    // El motivo no incluye la URL: el destino tampoco va a logs ni a DLQ.
    return new IllegalArgumentException("Destino HTTP rechazado (" + reason + ")", cause);
  }
}

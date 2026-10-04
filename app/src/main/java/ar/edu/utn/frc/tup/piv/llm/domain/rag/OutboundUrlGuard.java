package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Locale;

/** Valida el destino de una petición HTTP saliente antes de emitirla (HU 4477).
 * Existe por dos riesgos concretos del flujo de ingesta:
 *
 * <ul>
 *   <li><b>Fuga del token M2M.</b> Las rutas que viajan en el evento de Kafka
 *       ({@code downloadUrl}, {@code transcriptUrl}) se consumen contra el API
 *       Gateway con {@code Authorization: Bearer}. Si llega una URL absoluta, el
 *       cliente HTTP descarta la base configurada, emite la petición al host
 *       ajeno y le entrega el token de servicio. Por eso {@link
 *       #requireGatewayRelativePath(String)} exige una ruta relativa estricta:
 *       sin esquema, sin authority y sin traversal.
 *   <li><b>SSRF.</b> Las URL de LINK y VIDEO las carga un docente, no un
 *       servicio interno, así que pueden apuntar a loopback, redes privadas o a
 *       la metadata de la nube (169.254.169.254). {@link
 *       #requirePublicHttpUrl(String)} resuelve el host y rechaza cualquier
 *       dirección no pública. Debe invocarse <em>antes de cada</em> salto de
 *       redirect, no solo sobre la URL inicial.
 * </ul>
 *
 * Es una regla pura de JDK: sin Spring ni dependencias, y lanzando {@link
 * IllegalArgumentException} para que cada call site la traduzca a su excepción
 * de dominio con status 4xx, que el clasificador trata como permanente porque
 * reintentar no cambia el resultado. */
public final class OutboundUrlGuard {

  /** Máximo de redirects que se siguen antes de cortar la cadena. */
  public static final int MAX_REDIRECTS = 5;

  /** Política de destinos permitidos en una petición HTTP saliente. */
  public enum DestinationPolicy {
    /** Solo direcciones públicas. Es la política de producción, sin excepciones. */
    PUBLIC_ONLY,

    /** Cualquier dirección resoluble. Reservado a tests, cuyo servidor escucha en
     * loopback; nunca debe elegirse desde la configuración de la aplicación. */
    ANY
  }

  /** Esquema de red admitido para destinos externos. */
  private static final String HTTP = "http";

  /** Segundo esquema de red admitido para destinos externos. */
  private static final String HTTPS = "https";

  /** Prefijo de una ruta relativa al host (equivale a una authority vacía). */
  private static final String AUTHORITY_PREFIX = "//";

  /** Separador de segmentos de ruta. */
  private static final String SLASH = "/";

  /** Segmento de ruta que permitiría salir del prefijo del Gateway. */
  private static final String PARENT_SEGMENT = "..";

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

  /** Octeto alto del rango 100.64.0.0/10. */
  private static final int CGNAT_FIRST_OCTET = 100;

  /** Máscara para leer un byte {@code byte} como entero sin signo. */
  private static final int OCTET_MASK = 0xFF;

  /** Máscara del segundo octeto para 100.64.0.0/10. */
  private static final int CGNAT_SECOND_OCTET_MASK = 0xC0;

  /** Valor del segundo octeto para 100.64.0.0/10. */
  private static final int CGNAT_SECOND_OCTET = 64;

  /** Longitud en bytes de una dirección IPv4, tal como la representa Java. */
  private static final int IPV4_BYTE_LENGTH = 4;

  /** Longitud en bytes de una dirección IPv6, tal como la representa Java. */
  private static final int IPV6_BYTE_LENGTH = 16;

  /** Máscara de los siete primeros bits, todos en uno en el rango fc00::/7. */
  private static final int ULA_MASK = 0xFE;

  /** Valor de esos siete primeros bits para el rango fc00::/7. */
  private static final int ULA_MARKER = 0xFC;

  /** Prefijos IPv4 no públicos que {@code isSiteLocalAddress} no cubre: 0.0.0.0/8
   * (este host en esta red), 192.0.0.0/24 (asignaciones IETF) y 198.18.0.0/15
   * (benchmarking). Todos son alcanzables desde el contenedor y usarse para
   * pivotar hacia un servicio interno. */
  private static final List<String> RESERVED_IPV4_PREFIXES =
      List.of("0.", "192.0.0.", "198.18.", "198.19.");

  /** Escapes que el Gateway decodificaría como punto, barra o antidiagonal. */
  private static final List<String> FORBIDDEN_PATH_ESCAPES = List.of("%2e", "%2f", "%5c");

  private OutboundUrlGuard() {
    // Clase de reglas: no instanciable.
  }

  /** Exige que el destino sea una ruta interna del Gateway (HU 4477).
   *
   * <p>Rechaza con {@link IllegalArgumentException} toda ruta absoluta, con
   * esquema o con authority: {@code http://otro-host/x}, {@code file:///etc/passwd},
   * {@code //otro-host/x} (relativa de protocolo, que {@link URI} parsea como
   * authority) y cualquier barra invertida, que algunos clientes normalizan a
   * separador de ruta. También rechaza {@code ..} para que la ruta no pueda
   * escapar del prefijo del Gateway.
   *
   * <p>Los escapes {@code %2e}, {@code %2f} y {@code %5c} se rechazan sin
   * decodificar: las rutas que emite Cursos nunca los necesitan, y aceptarlos
   * permitiría que un {@code %2e%2e%2f} se convirtiera en traversal recién
   * cuando el Gateway lo decodifique, es decir fuera de esta validación.
   *
   * @param path ruta recibida en el evento de Kafka
   * @return la misma ruta, ya verificada
   * @throws IllegalArgumentException si no es una ruta relativa estricta */
  public static String requireGatewayRelativePath(String path) {
    if (path == null || path.isBlank()) {
      throw reject("la ruta está vacía");
    }
    String candidate = path.trim();
    if (!candidate.startsWith(SLASH)) {
      throw reject("solo se admiten rutas relativas que empiezan con /");
    }
    if (candidate.startsWith(AUTHORITY_PREFIX)) {
      throw reject("una ruta con // se interpreta como host authority");
    }
    if (candidate.indexOf('\\') >= 0) {
      throw reject("las barras invertidas pueden normalizarse a separador de ruta");
    }
    String lowerCased = candidate.toLowerCase(Locale.ROOT);
    for (String escape : FORBIDDEN_PATH_ESCAPES) {
      if (lowerCased.contains(escape)) {
        throw reject("la ruta no puede traer escapes de punto, barra ni antidiagonal");
      }
    }
    URI uri = parse(candidate);
    if (uri.isAbsolute() || uri.getScheme() != null || uri.getAuthority() != null) {
      throw reject("la ruta no puede traer esquema ni host");
    }
    String rawPath = uri.getRawPath();
    if (rawPath == null || !rawPath.startsWith(SLASH)) {
      throw reject("la ruta interna debe empezar con /");
    }
    for (String segment : rawPath.split(SLASH)) {
      if (PARENT_SEGMENT.equals(segment)) {
        throw reject("la ruta no puede contener segmentos ..");
      }
    }
    return candidate;
  }

  /** Exige que el destino sea una URL http/https pública (HU 4477).
   *
   * <p>Rechaza esquemas no HTTP ({@code file:}, {@code ftp:}, {@code gopher:}),
   * URLs sin host y cualquier host que resuelva a una dirección loopback,
   * link-local, site-local, multicast, unicast local IPv6 (fc00::/7), un rango
   * reservado o del rango 100.64.0.0/10. Si un host resuelve a varias IP se
   * rechazan todas las que no sean públicas: basta una para que el cliente termine
   * conectándose a la interna.
   *
   * <p><b>Riesgo aceptado:</b> la validación resuelve el nombre y descarta la
   * dirección; el cliente resuelve otra vez al conectar, así que un dominio bajo
   * control del docente con TTL muy corto puede devolver una IP pública en la
   * validación y una interna en la conexión (DNS rebinding). Cubrirlo exige
   * conectar por IP ya validada y fijar el {@code Host}, lo que rompe TLS y
   * redirecciones legítimas. Mitigación disponible cuando haga falta: resolver y
   * validar en cada salto (ya se hace) y lista de destinos permitidos en el borde.
   *
   * @param url URL a validar, incluida la de cada salto de redirect
   * @return la URL normalizada
   * @throws IllegalArgumentException si el destino no es una URL pública */
  public static URI requirePublicHttpUrl(String url) {
    return requirePublicHttpUrl(url, DestinationPolicy.PUBLIC_ONLY);
  }

  /** Igual que {@link #requirePublicHttpUrl(String)} pero con la política de
   * destinos indicada, para poder apuntar los tests a un servidor local.
   *
   * @param url URL a validar, incluida la de cada salto de redirect
   * @param policy destinos admitidos
   * @return la URL normalizada
   * @throws IllegalArgumentException si el destino no es una URL admisible */
  public static URI requirePublicHttpUrl(String url, DestinationPolicy policy) {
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
    requireResolvableHost(host, policy);
    return uri;
  }

  /** Resuelve el {@code Location} de un redirect contra la URL actual.
   *
   * <p>El header {@code Location} puede ser relativo ({@code /otra/ruta}) o
   * absoluto. Resolverlo permite revalidar con {@link #requirePublicHttpUrl}
   * antes de emitir la siguiente petición.
   *
   * @param currentUrl URL de la petición que devolvió el redirect
   * @param location valor crudo del header {@code Location}
   * @return la URL absoluta del siguiente salto
   * @throws IllegalArgumentException si el {@code Location} no se puede resolver */
  public static String resolveNextHop(String currentUrl, String location) {
    try {
      return URI.create(currentUrl).resolve(location).toString();
    } catch (IllegalArgumentException malformedLocation) {
      throw reject("el Location del redirect no es resoluble");
    }
  }

  /** Indica si la respuesta pide seguir a otro destino.
   *
   * <p>Los redirects se recorren a mano en los adaptadores para poder revalidar
   * el salto con {@link #requirePublicHttpUrl(String)}; delegarlos en el cliente
   * HTTP permitiría que un {@code Location} apuntara a la red interna.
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
      throw reject("el host no resuelve a ninguna dirección");
    }
    if (policy == DestinationPolicy.ANY) {
      return;
    }
    for (InetAddress address : addresses) {
      if (isForbiddenAddress(address)) {
        throw reject("el host apunta a un destino no público");
      }
    }
  }

  private static boolean isForbiddenAddress(InetAddress address) {
    return address.isAnyLocalAddress()
        || address.isLoopbackAddress()
        || address.isLinkLocalAddress()
        || address.isSiteLocalAddress()
        || address.isMulticastAddress()
        || isCarrierGradeNat(address)
        || isUniqueLocalIpv6(address)
        || isReservedIpv4(address);
  }

  /** Rango fc00::/7 (unicast local IPv6): el equivalente IPv6 de las redes
   * privadas, que {@code isSiteLocalAddress} no cubre. El caso {@code ::1} ya cae
   * en {@code isLoopbackAddress}.
   * @param address dirección ya resuelta
   * @return {@code true} si está en el rango fc00::/7 */
  private static boolean isUniqueLocalIpv6(InetAddress address) {
    byte[] octets = address.getAddress();
    return octets.length == IPV6_BYTE_LENGTH && (octets[0] & ULA_MASK) == ULA_MARKER;
  }

  /** Prefijos IPv4 reservados que {@code isSiteLocalAddress} no cubre.
   * @param address dirección ya resuelta
   * @return {@code true} si cae en 0.0.0.0/8, 192.0.0.0/24 o 198.18.0.0/15 */
  private static boolean isReservedIpv4(InetAddress address) {
    if (address.getAddress().length != IPV4_BYTE_LENGTH) {
      return false;
    }
    String dotted = address.getHostAddress();
    return RESERVED_IPV4_PREFIXES.stream().anyMatch(dotted::startsWith);
  }

  /** Rango 100.64.0.0/10: {@code isSiteLocalAddress} no lo cubre, pero lo usan
   * redes internas reales (Tailscale y afines), así que también se bloquea.
   * @param address dirección ya resuelta
   * @return {@code true} si está en el rango 100.64.0.0/10 */
  private static boolean isCarrierGradeNat(InetAddress address) {
    byte[] octets = address.getAddress();
    return octets.length == IPV4_BYTE_LENGTH
        && (octets[0] & OCTET_MASK) == CGNAT_FIRST_OCTET
        && (octets[1] & OCTET_MASK & CGNAT_SECOND_OCTET_MASK) == CGNAT_SECOND_OCTET;
  }

  private static URI parse(String candidate) {
    try {
      return new URI(candidate);
    } catch (URISyntaxException malformedUrl) {
      throw reject("no es una URI válida", malformedUrl);
    }
  }

  static IllegalArgumentException reject(String reason, Throwable cause) {
    // El motivo no incluye la URL: el destino tampoco va a logs ni a DLQ.
    return new IllegalArgumentException("Destino HTTP rechazado (" + reason + ")", cause);
  }

  static IllegalArgumentException reject(String reason) {
    return reject(reason, null);
  }
}

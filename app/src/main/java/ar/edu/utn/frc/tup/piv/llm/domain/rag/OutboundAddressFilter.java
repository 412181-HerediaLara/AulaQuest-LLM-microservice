package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.net.InetAddress;
import java.util.Arrays;
import java.util.List;

/** Decide si una dirección ya resuelta puede considerarse pública (HU 4477).
 * <p>Cubre los rangos que los predicados de {@link InetAddress} no alcanzan: el
 * unicast local IPv6 (fc00::/7), el carrier-grade NAT (100.64.0.0/10), el
 * prefijo NAT64 bien conocido (64:ff9b::/96), que traduce un IPv4 cualquiera a
 * IPv6, y los prefijos IPv4 reservados. Vive aparte de {@link OutboundUrlGuard}
 * porque son dos responsabilidades distintas: allí se valida la URL, aquí la IP. */
final class OutboundAddressFilter {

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
   * (benchmarking). Todos son alcanzables desde el contenedor y sirven para
   * pivotar hacia un servicio interno. */
  private static final List<String> RESERVED_IPV4_PREFIXES =
      List.of("0.", "192.0.0.", "198.18.", "198.19.");

  /** Prefijo NAT64 bien conocido (RFC 6052), 64:ff9b::/96: traduce IPv4 a IPv6,
   * así que {@code 64:ff9b::7f00:1} alcanza el loopback como si fuera pública.
   * Doce bytes: los 96 bits del prefijo. */
  private static final byte[] NAT64_PREFIX = {
    0x00, 0x64, (byte) 0xFF, (byte) 0x9B, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00
  };

  private OutboundAddressFilter() {
    // Clase de reglas: no instanciable.
  }

  /** @param address dirección ya resuelta
   * @return {@code true} si es loopback, link-local, site-local, multicast,
   *     unicast local IPv6, carrier-grade NAT, NAT64 o un rango reservado */
  static boolean isNonPublic(InetAddress address) {
    return address.isAnyLocalAddress()
        || address.isLoopbackAddress()
        || address.isLinkLocalAddress()
        || address.isSiteLocalAddress()
        || address.isMulticastAddress()
        || isCarrierGradeNat(address)
        || isUniqueLocalIpv6(address)
        || isNat64(address)
        || isReservedIpv4(address);
  }

  /** Prefijo NAT64 64:ff9b::/96: el traductor incrusta un IPv4 cualquiera en
   * los últimos 32 bits, así que {@code 64:ff9b::7f00:1} es el loopback y
   * {@code 64:ff9b::0a00:1} es una red privada. Solo se bloquea el prefijo bien
   * conocido: los del operador (RFC 8215) no son predecibles.
   * @param address dirección ya resuelta
   * @return {@code true} si cae en 64:ff9b::/96 */
  private static boolean isNat64(InetAddress address) {
    byte[] octets = address.getAddress();
    return octets.length == IPV6_BYTE_LENGTH
        && Arrays.equals(octets, 0, NAT64_PREFIX.length, NAT64_PREFIX, 0, NAT64_PREFIX.length);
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
}

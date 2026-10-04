package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.net.InetAddress;
import java.util.Arrays;
import java.util.List;

/** Clasifica las direcciones IP que un destino saliente no puede alcanzar.
 * Complementa a {@code InetAddress}, que no cubre CGNAT, ULA ni reservados. */
final class NonPublicAddress {

  /** Octeto alto del rango 100.64.0.0/10. */
  private static final int CGNAT_FIRST_OCTET = 100;

  /** Máscara para leer un byte como entero sin signo. */
  private static final int OCTET_MASK = 0xFF;

  /** Máscara del segundo octeto para 100.64.0.0/10. */
  private static final int CGNAT_SECOND_OCTET_MASK = 0xC0;

  /** Valor del segundo octeto para 100.64.0.0/10. */
  private static final int CGNAT_SECOND_OCTET = 64;

  /** Longitud en bytes de una dirección IPv4. */
  private static final int IPV4_BYTE_LENGTH = 4;

  /** Longitud en bytes de una dirección IPv6. */
  private static final int IPV6_BYTE_LENGTH = 16;

  /** Máscara de los siete primeros bits del rango fc00::/7. */
  private static final int ULA_MASK = 0xFE;

  /** Valor de esos siete primeros bits para el rango fc00::/7. */
  private static final int ULA_MARKER = 0xFC;

  /** Prefijo 64:ff9b::/96 (NAT64) en los 12 primeros bytes de la dirección:
   * traduce a IPv4, así que {@code 64:ff9b::7f00:1} equivale a 127.0.0.1. */
  private static final byte[] NAT64_PREFIX = {
    0, 0x64, (byte) 0xFF, (byte) 0x9B, 0, 0, 0, 0, 0, 0, 0, 0
  };

  /** Prefijos IPv4 reservados que {@code isSiteLocalAddress} no cubre:
   * 0.0.0.0/8, 192.0.0.0/24 y 198.18.0.0/15. */
  private static final List<String> RESERVED_IPV4_PREFIXES =
      List.of("0.", "192.0.0.", "198.18.", "198.19.");

  private NonPublicAddress() {
    // Clase de reglas: no instanciable.
  }

  /** @param address dirección ya resuelta
   * @return {@code true} si no es una dirección pública */
  static boolean matches(InetAddress address) {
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

  /** Rango fc00::/7, el equivalente IPv6 de las redes privadas.
   * @param address dirección ya resuelta
   * @return {@code true} si está en fc00::/7 */
  private static boolean isUniqueLocalIpv6(InetAddress address) {
    byte[] octets = address.getAddress();
    return octets.length == IPV6_BYTE_LENGTH && (octets[0] & ULA_MASK) == ULA_MARKER;
  }

  /** Rango 64:ff9b::/96: un gateway NAT64 lo traduciría a una IPv4 interna.
   * @param address dirección ya resuelta
   * @return {@code true} si está en 64:ff9b::/96 */
  private static boolean isNat64(InetAddress address) {
    byte[] octets = address.getAddress();
    return octets.length == IPV6_BYTE_LENGTH
        && Arrays.equals(octets, 0, NAT64_PREFIX.length, NAT64_PREFIX, 0, NAT64_PREFIX.length);
  }

  /** Prefijos IPv4 reservados que {@code isSiteLocalAddress} no cubre.
   * @param address dirección ya resuelta
   * @return {@code true} si cae en un prefijo reservado */
  private static boolean isReservedIpv4(InetAddress address) {
    if (address.getAddress().length != IPV4_BYTE_LENGTH) {
      return false;
    }
    String dotted = address.getHostAddress();
    return RESERVED_IPV4_PREFIXES.stream().anyMatch(dotted::startsWith);
  }

  /** Rango 100.64.0.0/10, usado por redes internas reales (Tailscale).
   * @param address dirección ya resuelta
   * @return {@code true} si está en 100.64.0.0/10 */
  private static boolean isCarrierGradeNat(InetAddress address) {
    byte[] octets = address.getAddress();
    return octets.length == IPV4_BYTE_LENGTH
        && (octets[0] & OCTET_MASK) == CGNAT_FIRST_OCTET
        && (octets[1] & OCTET_MASK & CGNAT_SECOND_OCTET_MASK) == CGNAT_SECOND_OCTET;
  }
}

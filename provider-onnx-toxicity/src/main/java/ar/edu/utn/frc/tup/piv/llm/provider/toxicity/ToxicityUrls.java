package ar.edu.utn.frc.tup.piv.llm.provider.toxicity;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Locale;
import java.util.regex.Pattern;

/** Regla de la URL base del servicio: la key viaja en una cabecera, así que
 * HTTPS siempre, y HTTP solo hacia la propia máquina (desarrollo local). */
public final class ToxicityUrls {
  /** Nombre de la propia máquina. */
  private static final String LOCALHOST = "localhost";
  /** Esquema seguro. */
  private static final String HTTPS = "https";
  /** Esquema admitido solo hacia loopback. */
  private static final String HTTP = "http";
  /** IPv4 literal: junto con IPv6 entre corchetes, lo único que se resuelve
   * sin consultar DNS. */
  private static final Pattern IPV4_LITERAL = Pattern.compile("\\d{1,3}(\\.\\d{1,3}){3}");

  private ToxicityUrls() { }

  /** @param baseUrl URL base, o {@code null}; se ignoran los espacios de los extremos
   * @return si es HTTPS, o HTTP hacia loopback */
  public static boolean isSafe(String baseUrl) {
    if (baseUrl == null || baseUrl.isBlank()) {
      return false;
    }
    URI uri;
    try {
      uri = URI.create(baseUrl.trim());
    } catch (IllegalArgumentException malformed) {
      return false;
    }
    String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
    String host = uri.getHost();
    if (host == null) {
      return false;
    }
    return HTTPS.equals(scheme) || (HTTP.equals(scheme) && isLoopbackHost(host));
  }

  /** {@code localhost} o una IP literal de loopback (127.0.0.0/8 o ::1); un
   * nombre cualquiera no se resuelve.
   * @param host host de la URL
   * @return si apunta a la propia máquina */
  private static boolean isLoopbackHost(String host) {
    if (LOCALHOST.equalsIgnoreCase(host)) {
      return true;
    }
    boolean bracketed = host.startsWith("[") && host.endsWith("]");
    String literal = bracketed ? host.substring(1, host.length() - 1) : host;
    if (!bracketed && !IPV4_LITERAL.matcher(literal).matches()) {
      return false;
    }
    try {
      return InetAddress.getByName(literal).isLoopbackAddress();
    } catch (UnknownHostException notAnAddress) {
      return false;
    }
  }
}

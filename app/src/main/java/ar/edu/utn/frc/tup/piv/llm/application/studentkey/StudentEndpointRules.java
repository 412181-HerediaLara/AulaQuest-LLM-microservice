package ar.edu.utn.frc.tup.piv.llm.application.studentkey;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.OutboundUrlGuard;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Locale;
import java.util.regex.Pattern;

/** Reglas, sin red, de la URL de la key de un alumno: solo https (http con la
 * propiedad de desarrollo), sin credenciales ni query, y un host que no sea
 * interno ni una IP privada, de loopback, link-local o de metadatos. Lo que el
 * host resuelve se comprueba en cada llamada (StudentEndpointPolicy). */
public final class StudentEndpointRules {
  /** Esquema seguro. */
  private static final String HTTPS = "https";
  /** Esquema solo de desarrollo. */
  private static final String HTTP = "http";
  /** Forma de una IPv4 literal, también decimal u hexadecimal. */
  private static final Pattern IPV4 = Pattern.compile("(?i)(0x[0-9a-f]+|\\d+)(\\.(0x[0-9a-f]+|\\d+))*");
  /** Nombres de host que nunca son públicos. */
  private static final Pattern INTERNAL_NAME = Pattern.compile("(?i)^(localhost|.*\\.(localhost|local|internal|lan|home))$");

  private StudentEndpointRules() { }

  /** @param baseUrl URL base del despliegue del ADMIN
   * @param insecure si se admiten http y destinos internos (solo desarrollo y tests)
   * @return si una key de alumno puede salir a esa URL */
  public static boolean acceptable(String baseUrl, boolean insecure) {
    URI uri;
    try {
      uri = URI.create(baseUrl == null ? "" : baseUrl.trim());
    } catch (IllegalArgumentException malformed) {
      return false;
    }
    String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
    boolean schemeOk = HTTPS.equals(scheme) || (insecure && HTTP.equals(scheme));
    boolean plain = uri.getUserInfo() == null && uri.getQuery() == null && uri.getFragment() == null;
    String host = uri.getHost();
    return schemeOk && plain && host != null && !host.isBlank() && (insecure || publicHost(host));
  }

  /** @param host host de la URL, ya sin corchetes
   * @return {@code false} si es un nombre interno o una IP literal no pública */
  static boolean publicHost(String host) {
    String name = host.startsWith("[") ? host.substring(1, host.length() - 1) : host;
    if (INTERNAL_NAME.matcher(name).matches()) {
      return false;
    }
    if (!IPV4.matcher(name).matches() && !name.contains(":")) {
      return true;
    }
    try {
      return !OutboundUrlGuard.isNonPublic(InetAddress.getByName(name));
    } catch (UnknownHostException literal) {
      return false;
    }
  }
}

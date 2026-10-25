package ar.edu.utn.frc.tup.piv.llm.provider.openai;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.Locale;

/** Regla de seguridad de la URL base: HTTPS siempre; HTTP solo contra loopback
 * (servidores locales). */
final class OpenAiBaseUrlPolicy {
  /** Host local admitido sobre HTTP. */
  private static final String LOCALHOST = "localhost";

  private OpenAiBaseUrlPolicy() { }

  /** @param baseUrl URL base a validar
   * @return {@code true} si la URL es HTTPS, o HTTP apuntando a loopback */
  static boolean isSafe(String baseUrl) {
    URI uri;
    try {
      uri = URI.create(baseUrl);
    } catch (IllegalArgumentException exception) {
      throw invalid(exception);
    }
    String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
    boolean https = "https".equals(scheme);
    return https || ("http".equals(scheme) && isLoopback(uri.getHost()));
  }

  /** @param cause causa original, o {@code null}
   * @return excepción de configuración inválida de la URL base */
  static ProviderException invalid(Throwable cause) {
    return new ProviderException("INVALID_CONFIGURATION", "baseUrl debe ser una URL HTTPS válida", cause,
        ProviderFailure.of(ProviderFailureCategory.INVALID_CONFIGURATION));
  }

  private static boolean isLoopback(String host) {
    if (host == null) {
      return false;
    }
    if (LOCALHOST.equalsIgnoreCase(host)) {
      return true;
    }
    try {
      return Arrays.stream(InetAddress.getAllByName(host)).anyMatch(InetAddress::isLoopbackAddress);
    } catch (UnknownHostException exception) {
      return false;
    }
  }
}

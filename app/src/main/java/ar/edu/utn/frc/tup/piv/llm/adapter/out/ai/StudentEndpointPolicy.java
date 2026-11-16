package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.StudentKeyCatalog;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import java.net.URI;
import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Destinos a los que puede salir la key de un alumno: la URL fija del
 * catálogo y un host de la lista permitida. Se valida al invocar, no solo al
 * guardar, porque la credencial pudo cambiar en la base después. */
@Component
class StudentEndpointPolicy {
  /** Alcance de la key de un alumno. */
  private static final String STUDENT = "STUDENT";
  /** Protocolo de OpenAI, que la key del alumno usa con la URL fija del catálogo. */
  private static final String OPENAI_PROTOCOL = "openai-compatible";
  /** Protocolo de Gemini, cuyo adaptador fija su propio host. */
  private static final String GEMINI_PROTOCOL = "gemini";
  /** Host único de Gemini. */
  private static final String GEMINI_HOST = "generativelanguage.googleapis.com";
  /** Protocolo de la cuenta de ChatGPT del alumno. */
  private static final String CODEX_PROTOCOL = "chatgpt-codex";
  /** Único esquema admitido para la URL de Codex. */
  private static final String HTTPS = "https";
  /** Hosts de salida por defecto de la key de un alumno. */
  static final String DEFAULT_HOSTS = "api.openai.com,generativelanguage.googleapis.com,chatgpt.com";

  /** Hosts permitidos. */
  private Set<String> allowed;

  /** @param hostsParam hosts separados por coma; vacío no admite ninguno */
  StudentEndpointPolicy(@Value("${llm.student-keys.allowed-hosts:" + DEFAULT_HOSTS + "}") String hostsParam) {
    this.allowed = hostsOf(hostsParam);
  }

  /** @param hostsParam hosts separados por coma; vacío no admite ninguno */
  void restrictTo(String hostsParam) {
    this.allowed = hostsOf(hostsParam);
  }

  /** @param credential credencial que está por invocarse
   * @throws ProviderException si es de un alumno y su destino no está permitido */
  void require(ProviderCredentialPort.Credential credential) {
    if (!STUDENT.equals(credential.scopeName())) {
      return;
    }
    String host = fixedHost(credential.providerKey(), credential.configuration());
    if (host == null || !allowed.contains(host)) {
      throw new ProviderException("STUDENT_ENDPOINT_NOT_ALLOWED",
          "El destino de la key del alumno no está permitido", null,
          ProviderFailure.of(ProviderFailureCategory.INVALID_CONFIGURATION));
    }
  }

  // Host del endpoint fijo del catálogo para ese protocolo, o null si la
  // credencial no es la del catálogo.
  private static String fixedHost(String protocol, Map<String, String> configuration) {
    if (OPENAI_PROTOCOL.equals(protocol)) {
      boolean fixed = configuration != null && configuration.size() == 1
          && StudentKeyCatalog.OPENAI_BASE_URL.equals(configuration.get("baseUrl"));
      return fixed ? URI.create(StudentKeyCatalog.OPENAI_BASE_URL).getHost().toLowerCase(Locale.ROOT) : null;
    }
    if (CODEX_PROTOCOL.equals(protocol)) {
      return codexHost(configuration);
    }
    return GEMINI_PROTOCOL.equals(protocol) && (configuration == null || configuration.isEmpty())
        ? GEMINI_HOST : null;
  }

  // La URL de Codex viene de la configuración del servicio; la lista permitida
  // sigue decidiendo si ese host puede recibir la cuenta del alumno.
  private static String codexHost(Map<String, String> configuration) {
    String baseUrl = configuration == null ? null : configuration.get("baseUrl");
    if (baseUrl == null) {
      return null;
    }
    try {
      URI uri = URI.create(baseUrl);
      return HTTPS.equals(uri.getScheme()) && uri.getHost() != null
          ? uri.getHost().toLowerCase(Locale.ROOT) : null;
    } catch (IllegalArgumentException invalid) {
      return null;
    }
  }

  private static Set<String> hostsOf(String hosts) {
    return hosts == null ? Set.of() : Arrays.stream(hosts.split(","))
        .map(host -> host.trim().toLowerCase(Locale.ROOT)).filter(host -> !host.isEmpty())
        .collect(Collectors.toUnmodifiableSet());
  }
}

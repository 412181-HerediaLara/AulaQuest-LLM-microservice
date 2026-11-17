package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentEndpointCheckPort;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.ByokProviderId;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.StudentEndpointRules;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.OutboundUrlGuard;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Destinos a los que puede salir la key de un alumno. La URL la fijó el
 * servidor al guardar (la del despliegue del ADMIN) y se vuelve a exigir en
 * cada llamada: https (http solo en desarrollo), solo {@code baseUrl}, un host
 * no interno que resuelva a IP públicas y, si se configura, en la lista de
 * hosts. Las redirecciones no se siguen (política {@code NEVER} del JDK). */
@Component
class StudentEndpointPolicy implements StudentEndpointCheckPort {
  /** Alcance de la key de un alumno. */
  private static final String STUDENT = "STUDENT";
  /** Campo de la URL base en la configuración pública. */
  private static final String BASE_URL = "baseUrl";
  /** Header de sesión que declara el ADMIN: único dato extra
   * junto a la URL base (el adaptador valida su nombre). */
  private static final String SESSION_HEADER = "sessionHeader";
  /** Hosts de salida por defecto: ninguna restricción adicional; cada key sale
   * al host del despliegue que el ADMIN habilitó. */
  static final String DEFAULT_HOSTS = "";
  /** Protocolo de la cuenta de ChatGPT del alumno. */
  private static final String CODEX_PROTOCOL = ByokProviderId.CHATGPT_CODEX;
  /** Único esquema admitido para la URL de Codex. */
  private static final String HTTPS = "https";
  /** Hosts propios de los adaptadores que no tienen URL configurable. */
  private static final Map<String, String> FIXED_HOSTS = Map.of(ByokProviderId.GEMINI,
      "generativelanguage.googleapis.com", ByokProviderId.ANTHROPIC, "api.anthropic.com");

  /** Hosts permitidos; vacío no agrega restricción. */
  private Set<String> allowed;
  /** Si se admiten http y destinos internos: solo desarrollo y tests. */
  private final boolean insecure;
  /** Resolución de nombres, reemplazable en pruebas. */
  private final Resolver resolver;

  /** @param hostsParam hosts separados por coma; vacío no agrega restricción */
  StudentEndpointPolicy(String hostsParam) {
    this(hostsParam, false, InetAddress::getAllByName);
  }

  /** @param hostsParam hosts separados por coma; vacío no agrega restricción
   * @param insecureParam {@code true} solo en desarrollo o tests */
  @Autowired
  StudentEndpointPolicy(@Value("${llm.student-keys.allowed-hosts:" + DEFAULT_HOSTS + "}") String hostsParam,
      @Value("${llm.student-keys.allow-insecure-http:false}") boolean insecureParam) {
    this(hostsParam, insecureParam, InetAddress::getAllByName);
  }

  StudentEndpointPolicy(String hostsParam, boolean insecureParam, Resolver resolverParam) {
    this.allowed = hostsOf(hostsParam);
    this.insecure = insecureParam;
    this.resolver = resolverParam;
  }

  /** @param hostsParam hosts separados por coma; vacío no agrega restricción */
  void restrictTo(String hostsParam) {
    this.allowed = hostsOf(hostsParam);
  }

  /** @param credential credencial que está por invocarse
   * @throws ProviderException si es de un alumno y su destino no está permitido */
  void require(ProviderCredentialPort.Credential credential) {
    if (!STUDENT.equals(credential.scopeName())) {
      return;
    }
    requireStudentEndpoint(credential.providerKey(), credential.configuration());
  }

  @Override
  public void requireStudentEndpoint(String providerKey, Map<String, String> configuration) {
    String host = hostOf(providerKey, configuration);
    boolean listed = allowed.isEmpty() || (host != null && allowed.contains(host));
    if (host == null || !listed || !resolvesToPublic(host)) {
      throw new ProviderException("STUDENT_ENDPOINT_NOT_ALLOWED",
          "El destino de la key del alumno no está permitido", null,
          ProviderFailure.of(ProviderFailureCategory.INVALID_CONFIGURATION));
    }
  }

  // Host del destino de la credencial, o null si no cumple las reglas de una
  // key de alumno.
  private String hostOf(String protocol, Map<String, String> configuration) {
    Map<String, String> config = configuration == null ? Map.of() : configuration;
    if (ByokProviderId.OPENAI_COMPATIBLE.equals(protocol)) {
      String baseUrl = config.get(BASE_URL);
      boolean expected = config.keySet().stream().allMatch(key -> BASE_URL.equals(key) || SESSION_HEADER.equals(key));
      boolean only = expected && baseUrl != null && StudentEndpointRules.acceptable(baseUrl, insecure);
      return only ? ByokProviderId.host(baseUrl) : null;
    }
    if (CODEX_PROTOCOL.equals(protocol)) {
      return codexHost(config);
    }
    return config.isEmpty() ? FIXED_HOSTS.get(protocol) : null;
  }

  // Cada dirección a la que resuelve el host tiene que ser pública. La
  // resolución llena la caché de nombres del JDK, que es la que usa el cliente
  // al conectar enseguida. Un host que no resuelve no conecta: falla después
  // como proveedor no disponible.
  private boolean resolvesToPublic(String host) {
    if (insecure) {
      return true;
    }
    try {
      return Arrays.stream(resolver.resolve(host)).noneMatch(OutboundUrlGuard::isNonPublic);
    } catch (UnknownHostException unresolved) {
      return true;
    }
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

  /** Resolución de un nombre de host a sus direcciones. */
  @FunctionalInterface
  interface Resolver {
    /** @param host nombre a resolver
     * @return todas sus direcciones
     * @throws UnknownHostException si no resuelve */
    InetAddress[] resolve(String host) throws UnknownHostException;
  }
}

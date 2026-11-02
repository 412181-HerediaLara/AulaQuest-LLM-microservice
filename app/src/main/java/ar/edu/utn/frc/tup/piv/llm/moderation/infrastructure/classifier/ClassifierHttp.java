package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.EconomicLedgerPort.Target;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.ProviderDispatchScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.GatewayPhysicalScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.PhysicalEvidence.Outcome;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/** HTTP común de los adapters de clasificadores. La API key sale de la
 * configuración y nunca se loguea: un fallo registra proveedor, latencia y
 * status, sin key, sin texto y sin cuerpo de respuesta. */
public final class ClassifierHttp {

  /** Logger de la clase. */
  private static final Logger LOG = LoggerFactory.getLogger(ClassifierHttp.class);
  /** Tope del timeout de conexión, en ms. */
  private static final int MAX_CONNECT_TIMEOUT_MS = 200;
  /** Nanosegundos por milisegundo. */
  private static final long NANOS_PER_MILLI = 1_000_000L;

  /** Actual destination captured by the assignment adapter. */
  private static final ThreadLocal<Target> TARGET = new ThreadLocal<>();

  private ClassifierHttp() { }

  static <T> T withTarget(Target target, Supplier<T> body) {
    Target previous = TARGET.get();
    TARGET.set(target);
    try {
      return body.get();
    } finally {
      if (previous == null) {
        TARGET.remove();
      } else {
        TARGET.set(previous);
      }
    }
  }

  /** @param baseUrl URL base del proveedor
   * @param apiKey API key (vacía: sin Authorization)
   * @param timeoutMs timeout de lectura, en ms
   * @return cliente HTTP configurado */
  static RestClient client(String baseUrl, String apiKey, int timeoutMs) {
    RestClient.Builder builder = baseBuilder(baseUrl, timeoutMs);
    if (apiKey != null && !apiKey.isBlank()) {
      builder.defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey);
    }
    return builder.build();
  }

  /** Para un proveedor propio que autentica con una cabecera y no con Bearer.
   * @param baseUrl URL base del proveedor
   * @param headerName cabecera de la API key (p. ej. {@code X-API-Key})
   * @param apiKey API key (vacía: sin la cabecera)
   * @param timeoutMs timeout de lectura, en ms
   * @return cliente HTTP configurado */
  static RestClient clientWithApiKeyHeader(
      String baseUrl, String headerName, String apiKey, int timeoutMs) {
    RestClient.Builder builder = baseBuilder(baseUrl, timeoutMs);
    if (apiKey != null && !apiKey.isBlank()) {
      builder.defaultHeader(headerName, apiKey);
    }
    return builder.build();
  }

  private static RestClient.Builder baseBuilder(String baseUrl, int timeoutMs) {
    SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
    factory.setConnectTimeout(Math.min(MAX_CONNECT_TIMEOUT_MS, timeoutMs));
    factory.setReadTimeout(timeoutMs);

    return RestClient.builder()
        .baseUrl(baseUrl)
        .requestFactory(factory)
        .defaultHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE);
  }

  /** Ejecuta la llamada y, si falla, loguea sin datos sensibles y relanza.
   * @param provider id del proveedor
   * @param model modelo configurado real
   * @param request llamada HTTP
   * @param <T> tipo de la respuesta
   * @return respuesta del proveedor */
  public static <T> T call(String provider, String model, Supplier<T> request) {
    ProviderDispatchScope.mark(ProviderDispatchScope.Stage.PREPARING);
    var session = GatewayPhysicalScope.currentAttempt();
    if (session != null) {
      session.prepare(TARGET.get() == null ? new Target(provider, model, null) : TARGET.get());
    }
    long start = System.nanoTime();
    ProviderDispatchScope.mark(ProviderDispatchScope.Stage.ENTERED);
    try {
      return request.get();
    } catch (RestClientResponseException e) {
      if (session != null) {
        session.failure(Outcome.FAILED);
      }
      logFailure(provider, start, String.valueOf(e.getStatusCode().value()));
      throw e;
    } catch (RuntimeException e) {
      if (session != null) {
        session.failure(Outcome.UNKNOWN);
      }
      logFailure(provider, start, e.getClass().getSimpleName());
      throw e;
    }
  }

  /** Guarda uso antes del parser sin fabricar contadores ausentes.
   * @param input entrada conocida
   * @param output salida conocida */
  public static void usage(Integer input, Integer output) {
    var session = GatewayPhysicalScope.currentAttempt();
    if (session != null) {
      session.reported(input, output);
    }
  }

  /** No cambia las excepciones ni las reglas de clasificación existentes.
   * @param parser parser funcional vigente
   * @param <T> resultado
   * @return veredicto */
  public static <T> T parsed(Supplier<T> parser) {
    try {
      return parser.get();
    } catch (RuntimeException failure) {
      var session = GatewayPhysicalScope.currentAttempt();
      if (session != null) {
        session.finish(Outcome.INVALID);
      }
      throw failure;
    }
  }

  /** @param provider id del proveedor
   * @param start inicio de la llamada, en ns
   * @param status status HTTP o tipo de error */
  private static void logFailure(String provider, long start, String status) {
    long latencyMs = (System.nanoTime() - start) / NANOS_PER_MILLI;
    LOG.warn("Moderation classifier '{}' failed after {} ms ({})", provider, latencyMs, status);
  }
}

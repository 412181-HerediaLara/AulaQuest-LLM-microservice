package ar.edu.utn.frc.tup.piv.llm.adapter.out.http;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseAiEnabledPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/** Lee {@code ai_enabled} de la cohorte en Courses por el Gateway
 * (LLM-EP02-H04), con caché corta en memoria. Ante falla usa el último
 * valor cacheado y, si no hay, no informa dato: nunca asume «con IA».
 * Corre en el camino de cada llamada de IA, por eso tiene timeout corto y
 * una espera tras fallar para no reintentar en cada llamada.
 * Reemplaza a la propiedad global provisional. */
@Primary
@Component
public class GatewayCourseAiEnabledClient implements CourseAiEnabledPort {
  /** Registro de fallos al consultar a Courses. */
  private static final Logger LOG =
      LoggerFactory.getLogger(GatewayCourseAiEnabledClient.class);

  /** Cliente HTTP hacia courses-service, vía el API Gateway. */
  private final RestClient client;

  /** Token de servicio M2M usado para autenticarse ante el Gateway. */
  private final String serviceToken;

  /** Vigencia del valor cacheado. */
  private final Duration ttl;

  /** Espera antes de volver a consultar tras una falla. */
  private final Duration failureBackoff;

  /** Reloj inyectable, para probar el vencimiento. */
  private final Clock clock;

  /** Último valor conocido por cohorte. */
  private final ConcurrentMap<UUID, CachedValue> cache =
      new ConcurrentHashMap<>();

  /** @param builder builder de {@link RestClient}
   * @param gatewayBaseUrl URL base del Gateway
   * @param serviceTokenParam token de servicio M2M
   * @param ttlSeconds vigencia de la caché, en segundos
   * @param backoffSeconds espera tras una falla, en segundos
   * @param timeoutMs timeout de conexión y de lectura, en milisegundos
   * @param clockParam reloj del servicio */
  public GatewayCourseAiEnabledClient(
      RestClient.Builder builder,
      @Value("${llm.courses.base-url}") String gatewayBaseUrl,
      @Value("${llm.courses.service-token}") String serviceTokenParam,
      @Value("${llm.courses.ai-enabled-cache-ttl-seconds:60}") long ttlSeconds,
      @Value("${llm.courses.ai-enabled-failure-backoff-seconds:10}")
          long backoffSeconds,
      @Value("${llm.courses.ai-enabled-timeout-ms:1500}") long timeoutMs,
      Clock clockParam) {
    this.client =
        builder
            .baseUrl(gatewayBaseUrl)
            .requestFactory(boundedWithoutRedirects(Duration.ofMillis(timeoutMs)))
            .build();
    this.serviceToken = serviceTokenParam;
    this.ttl = Duration.ofSeconds(ttlSeconds);
    this.failureBackoff = Duration.ofSeconds(backoffSeconds);
    this.clock = clockParam;
  }

  /** @param timeout límite de conexión y de lectura
   * @return factory que no sigue redirects: seguirlos mandaría el Bearer de
   *     este cliente a otro host */
  private static ClientHttpRequestFactory boundedWithoutRedirects(
      Duration timeout) {
    HttpClient http =
        HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NEVER)
            .connectTimeout(timeout)
            .build();
    JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(http);
    factory.setReadTimeout(timeout);
    return factory;
  }

  /** {@inheritDoc} */
  @Override
  public Optional<Boolean> findAiEnabled(UUID courseCohortId) {
    if (courseCohortId == null) {
      return Optional.empty();
    }
    Instant now = clock.instant();
    CachedValue cached = cache.get(courseCohortId);
    if (cached != null && now.isBefore(cached.expiresAt())) {
      return Optional.ofNullable(cached.aiEnabled());
    }
    Boolean lastKnown = cached == null ? null : cached.aiEnabled();
    try {
      CohortResponse response =
          client
              .get()
              .uri("/api/course/course-cohorts/{courseCohortId}", courseCohortId)
              .headers(this::propagateCorrelation)
              .accept(MediaType.APPLICATION_JSON)
              .retrieve()
              .body(CohortResponse.class);
      if (response == null || response.aiEnabled() == null) {
        return backOff(courseCohortId, lastKnown, now);
      }
      cache.put(
          courseCohortId, new CachedValue(response.aiEnabled(), now.plus(ttl)));
      return Optional.of(response.aiEnabled());
    } catch (RestClientResponseException exception) {
      if (HttpStatus.NOT_FOUND.isSameCodeAs(exception.getStatusCode())) {
        // Sin cohorte: no se asume «con IA» ni se reutiliza lo cacheado.
        return backOff(courseCohortId, null, now);
      }
      LOG.warn("Courses respondió {} al consultar ai_enabled",
          exception.getStatusCode().value());
      return backOff(courseCohortId, lastKnown, now);
    } catch (RuntimeException exception) {
      LOG.warn("No se pudo consultar ai_enabled a Courses: {}",
          exception.getClass().getSimpleName());
      return backOff(courseCohortId, lastKnown, now);
    }
  }

  /** Guarda el último valor conocido (o ninguno) por un lapso corto, para no
   * volver a llamar a Courses en cada invocación mientras falla.
   * @param courseCohortId cohorte consultada
   * @param lastKnown último valor conocido, o {@code null}
   * @param now instante de la consulta
   * @return el último valor conocido, o vacío si no hay */
  private Optional<Boolean> backOff(
      UUID courseCohortId, Boolean lastKnown, Instant now) {
    cache.put(courseCohortId, new CachedValue(lastKnown, now.plus(failureBackoff)));
    return Optional.ofNullable(lastKnown);
  }

  private void propagateCorrelation(MultiValueMap<String, String> headers) {
    headers.set(HttpHeaders.AUTHORIZATION, "Bearer " + serviceToken);
    String requestId = MDC.get(TraceContext.REQUEST_ID_MDC_KEY);
    headers.set(
        "X-Request-Id",
        requestId != null && !requestId.isBlank()
            ? requestId
            : UUID.randomUUID().toString());
    String traceparent = MDC.get(TraceContext.TRACEPARENT_MDC_KEY);
    if (traceparent != null && !traceparent.isBlank()) {
      headers.set("traceparent", traceparent);
    }
  }

  private record CachedValue(Boolean aiEnabled, Instant expiresAt) { }

  @JsonIgnoreProperties(ignoreUnknown = true)
  private record CohortResponse(@JsonProperty("ai_enabled") Boolean aiEnabled) { }
}

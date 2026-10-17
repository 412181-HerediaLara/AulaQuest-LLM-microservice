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
import java.util.concurrent.locks.ReentrantLock;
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
 * Corre en el camino de cada llamada de IA, por eso tiene timeout corto,
 * una espera tras fallar y una sola consulta en vuelo por cohorte.
 * Reemplaza a la propiedad global provisional. */
@Primary
@Component
public class GatewayCourseAiEnabledClient implements CourseAiEnabledPort {
  /** Espera antes de volver a consultar tras una falla. */
  private static final Duration FAILURE_BACKOFF = Duration.ofSeconds(10);

  /** Tope de cohortes en la caché; al llegar se desalojan entradas. */
  private static final int MAX_CACHED_COHORTS = 1000;

  /** Cantidad de candados: cohortes distintas pueden compartir uno. */
  private static final int LOCK_STRIPES = 64;

  /** Registro de fallos al consultar a Courses. */
  private static final Logger LOG =
      LoggerFactory.getLogger(GatewayCourseAiEnabledClient.class);

  /** Cliente HTTP hacia courses-service, vía el API Gateway. */
  private final RestClient client;

  /** Token M2M para Courses: estático o renovable. */
  private final CourseServiceBearerToken serviceToken;

  /** Vigencia del valor cacheado. */
  private final Duration ttl;

  /** Reloj inyectable, para probar el vencimiento. */
  private final Clock clock;

  /** Último valor conocido por cohorte. */
  private final ConcurrentMap<UUID, CachedValue> cache =
      new ConcurrentHashMap<>();

  /** Candados que serializan la consulta de una misma cohorte. */
  private final ReentrantLock[] locks = new ReentrantLock[LOCK_STRIPES];

  /** @param builder builder de {@link RestClient}
   * @param gatewayBaseUrl URL base del Gateway
   * @param serviceTokenParam token M2M para Courses, estático o renovable
   * @param ttlSeconds vigencia de la caché, en segundos
   * @param timeoutMs timeout de conexión y de lectura, en ms
   * @param clockParam reloj del servicio */
  public GatewayCourseAiEnabledClient(
      RestClient.Builder builder,
      @Value("${llm.courses.base-url}") String gatewayBaseUrl,
      CourseServiceBearerToken serviceTokenParam,
      @Value("${llm.courses.ai-enabled-cache-ttl-seconds:60}") long ttlSeconds,
      @Value("${llm.courses.ai-enabled-timeout-ms:1500}") long timeoutMs,
      Clock clockParam) {
    this.client =
        builder
            .baseUrl(gatewayBaseUrl)
            .requestFactory(boundedWithoutRedirects(Duration.ofMillis(timeoutMs)))
            .build();
    this.serviceToken = serviceTokenParam;
    this.ttl = Duration.ofSeconds(ttlSeconds);
    this.clock = clockParam;
    for (int i = 0; i < LOCK_STRIPES; i++) {
      locks[i] = new ReentrantLock();
    }
  }

  /** @param timeout límite de conexión y de lectura
   * @return factory que no sigue redirects: seguirlos mandaría el Bearer de
   *     este cliente a otro host */
  private static ClientHttpRequestFactory boundedWithoutRedirects(
      Duration timeout) {
    JdkClientHttpRequestFactory factory =
        new JdkClientHttpRequestFactory(
            HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(timeout)
                .build());
    factory.setReadTimeout(timeout);
    return factory;
  }

  /** {@inheritDoc} */
  @Override
  public Optional<Boolean> findAiEnabled(UUID courseCohortId) {
    if (courseCohortId == null) {
      return Optional.empty();
    }
    CachedValue current = cache.get(courseCohortId);
    if (isFresh(current)) {
      return Optional.ofNullable(current.aiEnabled());
    }
    ReentrantLock lock = lockFor(courseCohortId);
    lock.lock();
    try {
      // Otro hilo pudo refrescar el valor mientras este esperaba el candado.
      current = cache.get(courseCohortId);
      if (isFresh(current)) {
        return Optional.ofNullable(current.aiEnabled());
      }
      return refresh(courseCohortId, current);
    } finally {
      lock.unlock();
    }
  }

  /** @return número de cohortes en la caché; visible para las pruebas */
  int cachedCohorts() {
    return cache.size();
  }

  private ReentrantLock lockFor(UUID courseCohortId) {
    return locks[Math.floorMod(courseCohortId.hashCode(), LOCK_STRIPES)];
  }

  private boolean isFresh(CachedValue value) {
    return value != null && clock.instant().isBefore(value.expiresAt());
  }

  /** Consulta a Courses y deja el resultado en la caché.
   * @param courseCohortId cohorte consultada
   * @param stale valor vencido de la cohorte, o {@code null}
   * @return el dato informado, el último conocido o vacío */
  private Optional<Boolean> refresh(UUID courseCohortId, CachedValue stale) {
    Boolean lastKnown = stale == null ? null : stale.aiEnabled();
    Instant now = clock.instant();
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
      store(
          courseCohortId,
          new CachedValue(response.aiEnabled(), now.plus(ttl), false));
      return Optional.of(response.aiEnabled());
    } catch (RestClientResponseException exception) {
      if (HttpStatus.NOT_FOUND.isSameCodeAs(exception.getStatusCode())) {
        // Sin cohorte: no se asume «con IA» ni se reutiliza lo cacheado.
        return backOff(courseCohortId, null, now);
      }
      logFailure(stale, "HTTP " + exception.getStatusCode().value());
      return backOff(courseCohortId, lastKnown, now);
    } catch (RuntimeException exception) {
      logFailure(stale, exception.getClass().getSimpleName());
      return backOff(courseCohortId, lastKnown, now);
    }
  }

  /** WARN la primera vez que falla una cohorte y DEBUG mientras siga
   * fallando, para no emitir un WARN por cohorte en cada reintento.
   * @param stale entrada anterior de la cohorte, o {@code null}
   * @param reason causa resumida de la falla */
  private static void logFailure(CachedValue stale, String reason) {
    if (stale != null && stale.failed()) {
      LOG.debug("Courses sigue sin responder ai_enabled: {}", reason);
    } else {
      LOG.warn("No se pudo consultar ai_enabled a Courses: {}", reason);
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
    store(
        courseCohortId,
        new CachedValue(lastKnown, now.plus(FAILURE_BACKOFF), true));
    return Optional.ofNullable(lastKnown);
  }

  /** Guarda un valor respetando el tope de la caché.
   * @param courseCohortId cohorte del valor
   * @param value valor a guardar */
  private void store(UUID courseCohortId, CachedValue value) {
    if (cache.size() >= MAX_CACHED_COHORTS && !cache.containsKey(courseCohortId)) {
      Instant now = clock.instant();
      cache.values().removeIf(entry -> !now.isBefore(entry.expiresAt()));
      if (cache.size() >= MAX_CACHED_COHORTS) {
        cache.keySet().stream().findFirst().ifPresent(cache::remove);
      }
    }
    cache.put(courseCohortId, value);
  }

  private void propagateCorrelation(MultiValueMap<String, String> headers) {
    // Si el emisor falla, la excepción cae en refresh() y se aplica la espera.
    headers.set(HttpHeaders.AUTHORIZATION, "Bearer " + serviceToken.value());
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

  private record CachedValue(
      Boolean aiEnabled, Instant expiresAt, boolean failed) { }

  @JsonIgnoreProperties(ignoreUnknown = true)
  private record CohortResponse(@JsonProperty("ai_enabled") Boolean aiEnabled) { }
}

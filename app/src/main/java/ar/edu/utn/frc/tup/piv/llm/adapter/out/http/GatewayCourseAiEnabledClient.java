package ar.edu.utn.frc.tup.piv.llm.adapter.out.http;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseAiEnabledCacheEvictionPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseAiEnabledPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseCalibrationPermissionPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CalibrationPermission;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.locks.ReentrantLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Primary;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/** Lee ai_enabled, calibration_status y ai_requested_at de la cohorte en
 * Courses por el Gateway, con caché corta. Ante falla, ai_enabled usa el
 * último valor conocido; el permiso de calibración nunca reutiliza un valor
 * viejo: informa UNAVAILABLE. Tiene timeout corto, una espera tras fallar y
 * una sola consulta en vuelo por cohorte. */
@Primary
@Component
public class GatewayCourseAiEnabledClient
    implements CourseAiEnabledPort, CourseCalibrationPermissionPort, CourseAiEnabledCacheEvictionPort {
  /** Espera antes de volver a consultar tras una falla. */
  private static final Duration FAILURE_BACKOFF = Duration.ofSeconds(10);

  /** Tope de cohortes en la caché; al llegar se desalojan entradas. */
  private static final int MAX_CACHED_COHORTS = 1000;

  /** Cantidad de candados: cohortes distintas pueden compartir uno. */
  private static final int LOCK_STRIPES = 64;

  /** Estado de Cursos que habilita un pedido de IA. */
  private static final String STATUS_PENDING = "PENDING";

  /** Vigencia del permiso de calibración por defecto: corta para ver el pedido
   * recién registrado sin consultar a Cursos en cada caso de la corrida. */
  private static final long DEFAULT_CALIBRATION_TTL_SECONDS = 3;
  /** Vigencia por defecto de la caché de {@code ai_enabled}, en segundos. */
  private static final long DEFAULT_AI_ENABLED_TTL_SECONDS = 10;
  /** Timeout por defecto de conexión y de lectura, en ms. */
  private static final long DEFAULT_TIMEOUT_MS = 1500;

  /** Registro de fallos al consultar a Courses. */
  private static final Logger LOG =
      LoggerFactory.getLogger(GatewayCourseAiEnabledClient.class);

  /** Cliente HTTP hacia courses-service, vía el API Gateway. */
  private final RestClient client;

  /** Organization-bound M2M token for Courses. */
  private final OrganizationServiceToken serviceToken;

  /** Vigencia del valor de {@code ai_enabled} cacheado. */
  private final Duration ttl;

  /** Vigencia del permiso de calibración cacheado. */
  private final Duration calibrationTtl;

  /** Reloj inyectable, para probar el vencimiento. */
  private final Clock clock;

  /** Organization the M2M call states to Courses as {@code organization_id}. */
  private final CourseCallOrganization callOrganization;

  /** Último valor conocido por cohorte. */
  private final ConcurrentMap<UUID, CourseAiEnabledEntries.CachedValue> cache =
      new ConcurrentHashMap<>();

  /** Candados que serializan la consulta de una misma cohorte. */
  private final ReentrantLock[] locks = new ReentrantLock[LOCK_STRIPES];

  /** @param builder builder de {@link RestClient}
   * @param gatewayBaseUrl URL base del Gateway
   * @param serviceTokenParam organization-bound M2M token for Courses
   * @param ttlSeconds vigencia de la caché de {@code ai_enabled}, en segundos
   * @param timeoutMs timeout de conexión y de lectura, en ms
   * @param clockParam reloj del servicio */
  public GatewayCourseAiEnabledClient(
      RestClient.Builder builder,
      @Value("${llm.courses.base-url}") String gatewayBaseUrl,
      OrganizationServiceToken serviceTokenParam,
      @Value("${llm.courses.ai-enabled-cache-ttl-seconds:10}") long ttlSeconds,
      @Value("${llm.courses.ai-enabled-timeout-ms:1500}") long timeoutMs,
      Clock clockParam) {
    this(builder, gatewayBaseUrl, serviceTokenParam, ttlSeconds, timeoutMs,
        DEFAULT_CALIBRATION_TTL_SECONDS, clockParam);
  }

  GatewayCourseAiEnabledClient(
      RestClient.Builder builder,
      String gatewayBaseUrl,
      OrganizationServiceToken serviceTokenParam,
      long ttlSeconds,
      long timeoutMs,
      long calibrationTtlSeconds,
      Clock clockParam) {
    this(builder, gatewayBaseUrl, serviceTokenParam,
        new CacheSettings(ttlSeconds, timeoutMs, calibrationTtlSeconds), clockParam,
        CourseCallOrganization.NONE);
  }

  /** @param builder builder de {@link RestClient}
   * @param gatewayBaseUrl URL base del Gateway
   * @param serviceTokenParam organization-bound M2M token for Courses
   * @param environment propiedades {@code llm.courses.*} de la caché y del timeout
   * @param clockParam reloj del servicio
   * @param callOrganizationParam organización que la llamada M2M informa a Courses */
  @Autowired
  GatewayCourseAiEnabledClient(
      RestClient.Builder builder,
      @Value("${llm.courses.base-url}") String gatewayBaseUrl,
      OrganizationServiceToken serviceTokenParam,
      Environment environment,
      Clock clockParam,
      CourseCallOrganization callOrganizationParam) {
    this(builder, gatewayBaseUrl, serviceTokenParam,
        new CacheSettings(
            environment.getProperty(
                "llm.courses.ai-enabled-cache-ttl-seconds", Long.class, DEFAULT_AI_ENABLED_TTL_SECONDS),
            environment.getProperty(
                "llm.courses.ai-enabled-timeout-ms", Long.class, DEFAULT_TIMEOUT_MS),
            environment.getProperty(
                "llm.courses.calibration-permission-cache-ttl-seconds", Long.class,
                DEFAULT_CALIBRATION_TTL_SECONDS)),
        clockParam, callOrganizationParam);
  }

  /** @param builder builder de {@link RestClient}
   * @param gatewayBaseUrl URL base del Gateway
   * @param serviceTokenParam organization-bound M2M token for Courses
   * @param settings vigencias de la caché y timeout de la llamada
   * @param clockParam reloj del servicio
   * @param callOrganizationParam organización que la llamada M2M informa a Courses */
  GatewayCourseAiEnabledClient(
      RestClient.Builder builder,
      String gatewayBaseUrl,
      OrganizationServiceToken serviceTokenParam,
      CacheSettings settings,
      Clock clockParam,
      CourseCallOrganization callOrganizationParam) {
    this.callOrganization = callOrganizationParam;
    this.client =
        builder
            .baseUrl(gatewayBaseUrl)
            .requestFactory(boundedWithoutRedirects(Duration.ofMillis(settings.timeoutMs())))
            .build();
    this.serviceToken = serviceTokenParam;
    this.ttl = Duration.ofSeconds(settings.ttlSeconds());
    this.calibrationTtl = Duration.ofSeconds(settings.calibrationTtlSeconds());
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
    return Optional.ofNullable(getCachedOrRefresh(courseCohortId).aiEnabled());
  }

  /** {@inheritDoc} */
  @Override
  public Optional<CourseAiStatus> findStatus(UUID courseCohortId) {
    if (courseCohortId == null) {
      return Optional.empty();
    }
    return toStatus(getCachedOrRefresh(courseCohortId));
  }

  /** {@inheritDoc} */
  @Override
  public void evict(UUID courseCohortIdParam) {
    if (courseCohortIdParam == null) {
      return;
    }
    ReentrantLock lock = lockFor(courseCohortIdParam);
    lock.lock();
    try {
      // El valor es obsoleto: si Cursos falla, no debe volver a habilitar gasto.
      cache.remove(courseCohortIdParam);
    } finally {
      lock.unlock();
    }
  }

  private CourseAiEnabledEntries.CachedValue getCachedOrRefresh(UUID courseCohortId) {
    CourseAiEnabledEntries.CachedValue current = cache.get(courseCohortId);
    if (CourseAiEnabledEntries.isAiEnabledFresh(current, clock)) {
      return current;
    }
    ReentrantLock lock = lockFor(courseCohortId);
    lock.lock();
    try {
      // Otro hilo pudo refrescar el valor mientras este esperaba el candado.
      current = cache.get(courseCohortId);
      if (CourseAiEnabledEntries.isAiEnabledFresh(current, clock)) {
        return current;
      }
      return refresh(courseCohortId, current);
    } finally {
      lock.unlock();
    }
  }

  private static Optional<CourseAiStatus> toStatus(CourseAiEnabledEntries.CachedValue value) {
    if (value == null || value.notFound() || value.aiEnabled() == null) {
      return Optional.empty();
    }
    return Optional.of(new CourseAiStatus(value.aiEnabled(), value.calibrationStatus()));
  }

  /** {@inheritDoc} */
  @Override
  public CalibrationPermission permissionOf(UUID courseCohortId) {
    if (courseCohortId == null) {
      return CalibrationPermission.UNAVAILABLE;
    }
    CourseAiEnabledEntries.CachedValue current = cache.get(courseCohortId);
    if (CourseAiEnabledEntries.isCalibrationFresh(current, clock)) {
      return CourseAiEnabledEntries.permissionFrom(current);
    }
    ReentrantLock lock = lockFor(courseCohortId);
    lock.lock();
    try {
      current = cache.get(courseCohortId);
      if (CourseAiEnabledEntries.isCalibrationFresh(current, clock)) {
        return CourseAiEnabledEntries.permissionFrom(current);
      }
      return CourseAiEnabledEntries.permissionFrom(refresh(courseCohortId, current));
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




  /**
   * Consulta a Courses y deja el resultado en la caché.
   * @param courseCohortId cohorte consultada
   * @param stale valor vencido de la cohorte, o {@code null}
   * @return el estado informado, el último conocido o una entrada fallida
   */
  private CourseAiEnabledEntries.CachedValue refresh(UUID courseCohortId, CourseAiEnabledEntries.CachedValue stale) {
    Instant now = clock.instant();
    try {
      // The token carries the organization; organization_id is only compared by
      // Courses against the header the Gateway writes from the token claim.
      Optional<UUID> organizationId = callOrganization.forCourse(courseCohortId);
      if (organizationId.isEmpty()) {
        return failedValue(null, now, true);
      }
      CohortResponse response =
          client
              .get()
              .uri("/api/course/course-cohorts/{courseCohortId}?"
                      + CourseCallOrganization.ORGANIZATION_PARAM + "={organizationId}",
                  courseCohortId, organizationId.get())
              .headers(headers -> propagateCorrelation(headers, organizationId.get()))
              .accept(MediaType.APPLICATION_JSON)
              .retrieve()
              .body(CohortResponse.class);
      if (response == null || response.aiEnabled() == null) {
        return backOff(courseCohortId, stale, now, false);
      }
      CourseAiEnabledEntries.CachedValue fresh =
          new CourseAiEnabledEntries.CachedValue(
              response.aiEnabled(),
              response.calibrationStatus(),
              response.aiRequestedAt(),
              now.plus(ttl),
              now.plus(calibrationTtl),
              false,
              false);
      store(courseCohortId, fresh);
      return fresh;
    } catch (RestClientResponseException exception) {
      if (HttpStatus.NOT_FOUND.isSameCodeAs(exception.getStatusCode())) {
        // Sin cohorte: no se asume «con IA» ni se reutiliza lo cacheado.
        return backOff(courseCohortId, null, now, true);
      }
      CourseAiEnabledEntries.logFailure(LOG, stale, "HTTP " + exception.getStatusCode().value());
      return backOff(courseCohortId, stale, now, false);
    } catch (RuntimeException exception) {
      CourseAiEnabledEntries.logFailure(LOG, stale, exception.getClass().getSimpleName());
      return backOff(courseCohortId, stale, now, false);
    }
  }


  /** Guarda el último valor conocido para no reintentar mientras falla.
   * @param courseCohortId cohorte consultada
   * @param lastKnown estado anterior, o {@code null}
   * @param now instante de la consulta
   * @param notFound true si Courses informó que la cohorte no existe
   * @return la entrada fallida guardada */
  private CourseAiEnabledEntries.CachedValue backOff(
      UUID courseCohortId, CourseAiEnabledEntries.CachedValue lastKnown, Instant now, boolean notFound) {
    CourseAiEnabledEntries.CachedValue value = failedValue(lastKnown, now, notFound);
    store(courseCohortId, value);
    return value;
  }

  private static CourseAiEnabledEntries.CachedValue failedValue(
      CourseAiEnabledEntries.CachedValue lastKnown, Instant now, boolean notFound) {
    return new CourseAiEnabledEntries.CachedValue(
            lastKnown == null ? null : lastKnown.aiEnabled(),
            lastKnown == null ? null : lastKnown.calibrationStatus(),
            lastKnown == null ? null : lastKnown.aiRequestedAt(),
            now.plus(FAILURE_BACKOFF),
            now.plus(FAILURE_BACKOFF),
            true,
            notFound);
  }

  /** Guarda un valor respetando el tope de la caché.
   * @param courseCohortId cohorte del valor
   * @param value valor a guardar */
  private void store(UUID courseCohortId, CourseAiEnabledEntries.CachedValue value) {
    if (cache.size() >= MAX_CACHED_COHORTS && !cache.containsKey(courseCohortId)) {
      Instant now = clock.instant();
      cache.values().removeIf(entry -> !now.isBefore(entry.aiEnabledExpiresAt())
          && !now.isBefore(entry.calibrationExpiresAt()));
      if (cache.size() >= MAX_CACHED_COHORTS) {
        cache.keySet().stream().findFirst().ifPresent(cache::remove);
      }
    }
    cache.put(courseCohortId, value);
  }

  private void propagateCorrelation(MultiValueMap<String, String> headers, UUID organizationId) {
    // Si el emisor falla, la excepción cae en refresh() y se aplica la espera.
    headers.set(HttpHeaders.AUTHORIZATION, "Bearer " + serviceToken.forCourses(organizationId));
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


  @JsonIgnoreProperties(ignoreUnknown = true)
  private record CohortResponse(
      @JsonProperty("ai_enabled") Boolean aiEnabled,
      @JsonProperty("calibration_status") String calibrationStatus,
      @JsonProperty("ai_requested_at") OffsetDateTime aiRequestedAt) { }

  /** @param ttlSeconds vigencia de la caché de {@code ai_enabled}, en segundos
   * @param timeoutMs timeout de conexión y de lectura, en ms
   * @param calibrationTtlSeconds vigencia del permiso de calibración, en segundos */
  record CacheSettings(long ttlSeconds, long timeoutMs, long calibrationTtlSeconds) { }
}

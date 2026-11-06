package ar.edu.utn.frc.tup.piv.llm.adapter.out.http;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext.OrganizationScopeUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseRosterPort;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.locks.ReentrantLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/**
 * Lee como servicio los participantes de una cohorte en Cursos, por el Gateway:
 * {@code GET /api/course/course-cohorts/{id}/participants} (rol MS y scope
 * {@code course.enrollment.read}, el mismo de la consulta de membresía). Solo
 * conserva usuario y rol. Cachea el roster unos segundos, con una sola lectura
 * en vuelo por cohorte.
 */
@Component
public class GatewayCoursesRosterClient implements CourseRosterPort {
  /** Registro de diagnóstico; nunca incluye el token ni el cuerpo. */
  private static final Logger LOG = LoggerFactory.getLogger(GatewayCoursesRosterClient.class);
  /** Tope de página que acepta Cursos para participantes. */
  private static final int PAGE_SIZE = 100;
  /** Tope de páginas: corta una paginación que no termina. */
  private static final int MAX_PAGES = 100;
  /** Dependencia consultada, para {@code params.dependency}. */
  private static final String COURSES = "courses";
  /** Detalle cuando Courses no responde. */
  private static final String COURSES_UNAVAILABLE = "Courses no está disponible";

  /** Vigencia por defecto del roster cacheado, en segundos. */
  private static final long DEFAULT_TTL_SECONDS = 30;
  /** Timeout de conexión y de lectura por defecto, en milisegundos. */
  private static final long DEFAULT_TIMEOUT_MS = 5000;
  /** Tope de cohortes en la caché; al llegar se desalojan entradas. */
  private static final int MAX_CACHED_COHORTS = 1000;
  /** Cantidad de candados: cohortes distintas pueden compartir uno. */
  private static final int LOCK_STRIPES = 64;

  /** Cliente HTTP hacia courses-service, vía el API Gateway. */
  private final RestClient client;
  /** Token Bearer M2M, con la regla compartida por los clientes de Courses. */
  private final OrganizationServiceToken bearerToken;
  /** Vigencia del roster cacheado. */
  private final Duration ttl;
  /** Reloj inyectable, para probar el vencimiento. */
  private final Clock clock;
  /** Último roster leído por cohorte; una falla de Cursos no se cachea. */
  private final ConcurrentMap<UUID, CachedRoster> cache = new ConcurrentHashMap<>();
  /** Candados que dejan una sola lectura en vuelo por cohorte. */
  private final ReentrantLock[] locks = new ReentrantLock[LOCK_STRIPES];
  /** Organización que la llamada M2M declara a Cursos como {@code organization_id}. */
  private final CourseCallOrganization callOrganization;

  /** @param builder builder de {@link RestClient}
   * @param gatewayBaseUrl URL base del Gateway para llamadas a Courses
   * @param bearerTokenParam token Bearer M2M hacia Courses */
  GatewayCoursesRosterClient(
      RestClient.Builder builder, String gatewayBaseUrl, OrganizationServiceToken bearerTokenParam) {
    this(builder, gatewayBaseUrl, bearerTokenParam, DEFAULT_TTL_SECONDS, Clock.systemUTC());
  }

  /** @param builder builder de {@link RestClient}
   * @param gatewayBaseUrl URL base del Gateway para llamadas a Courses
   * @param bearerTokenParam token Bearer M2M hacia Courses
   * @param ttlSeconds vigencia del roster cacheado, en segundos
   * @param clockParam reloj del servicio */
  GatewayCoursesRosterClient(
      RestClient.Builder builder,
      String gatewayBaseUrl,
      OrganizationServiceToken bearerTokenParam,
      long ttlSeconds,
      Clock clockParam) {
    this(builder, gatewayBaseUrl, bearerTokenParam, ttlSeconds, DEFAULT_TIMEOUT_MS, clockParam);
  }

  /** @param builder builder de {@link RestClient}
   * @param gatewayBaseUrl URL base del Gateway para llamadas a Courses
   * @param bearerTokenParam token Bearer M2M hacia Courses
   * @param ttlSeconds vigencia del roster cacheado, en segundos
   * @param timeoutMs timeout de conexión y de lectura, en milisegundos
   * @param clockParam reloj del servicio */
  GatewayCoursesRosterClient(
      RestClient.Builder builder,
      String gatewayBaseUrl,
      OrganizationServiceToken bearerTokenParam,
      long ttlSeconds,
      long timeoutMs,
      Clock clockParam) {
    this(builder, gatewayBaseUrl, bearerTokenParam, ttlSeconds, timeoutMs, clockParam,
        CourseCallOrganization.NONE);
  }

  // Constructor de Spring: los seis parámetros del anterior más la
  // organización que se declara a Cursos como organization_id.
  @Autowired
  GatewayCoursesRosterClient(
      RestClient.Builder builder,
      @Value("${llm.courses.base-url}") String gatewayBaseUrl,
      OrganizationServiceToken bearerTokenParam,
      @Value("${llm.courses.roster-cache-ttl-seconds:30}") long ttlSeconds,
      @Value("${llm.courses.roster-timeout-ms:5000}") long timeoutMs,
      Clock clockParam,
      CourseCallOrganization callOrganizationParam) {
    this.client = builder
        .baseUrl(gatewayBaseUrl)
        .requestFactory(bounded(Duration.ofMillis(timeoutMs)))
        .build();
    this.ttl = Duration.ofSeconds(ttlSeconds);
    this.clock = clockParam;
    for (int i = 0; i < LOCK_STRIPES; i++) {
      locks[i] = new ReentrantLock();
    }
    this.bearerToken = bearerTokenParam;
    this.callOrganization = callOrganizationParam;
  }

  /** @param timeout límite de conexión y de lectura
   * @return factory acotada que no sigue redirects: seguirlos mandaría el
   *     Bearer de este cliente a otro host */
  private static ClientHttpRequestFactory bounded(Duration timeout) {
    JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
        HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NEVER)
            .connectTimeout(timeout)
            .build());
    factory.setReadTimeout(timeout);
    return factory;
  }

  /** {@inheritDoc} */
  @Override
  public Map<UUID, String> rolesOf(UUID courseCohortId, CallerIdentity caller) {
    return roster(courseCohortId, caller).roles();
  }

  /** {@inheritDoc} */
  @Override
  public Set<UUID> groupsOf(UUID courseCohortId, UUID userId, CallerIdentity caller) {
    return roster(courseCohortId, caller).groups().getOrDefault(userId, Set.of());
  }

  private CachedRoster roster(UUID courseCohortId, CallerIdentity caller) {
    CachedRoster current = cache.get(courseCohortId);
    if (isFresh(current)) {
      return current;
    }
    ReentrantLock lock = locks[Math.floorMod(courseCohortId.hashCode(), LOCK_STRIPES)];
    lock.lock();
    try {
      // Otro pedido pudo leer la cohorte mientras este esperaba el candado.
      current = cache.get(courseCohortId);
      if (isFresh(current)) {
        return current;
      }
      Fetched fetched = fetch(courseCohortId, caller);
      CachedRoster roster = new CachedRoster(Map.copyOf(fetched.roles()), Map.copyOf(fetched.groups()),
          clock.instant().plus(ttl));
      store(courseCohortId, roster);
      return roster;
    } finally {
      lock.unlock();
    }
  }

  /** @return número de cohortes en la caché; visible para las pruebas */
  int cachedCohorts() {
    return cache.size();
  }

  private boolean isFresh(CachedRoster value) {
    return value != null && clock.instant().isBefore(value.expiresAt());
  }

  /** Guarda un roster respetando el tope de la caché.
   * @param courseCohortId cohorte del roster
   * @param value roster a guardar */
  private void store(UUID courseCohortId, CachedRoster value) {
    if (cache.size() >= MAX_CACHED_COHORTS && !cache.containsKey(courseCohortId)) {
      Instant now = clock.instant();
      cache.values().removeIf(entry -> !now.isBefore(entry.expiresAt()));
      if (cache.size() >= MAX_CACHED_COHORTS) {
        cache.keySet().stream().findFirst().ifPresent(cache::remove);
      }
    }
    cache.put(courseCohortId, value);
  }

  private Fetched fetch(UUID courseCohortId, CallerIdentity caller) {
    Optional<UUID> organization;
    try {
      organization = callOrganization.forCourse(courseCohortId);
    } catch (RuntimeException exception) {
      throw CatalogCodes.unavailable(COURSES_UNAVAILABLE, COURSES, exception);
    }
    UUID organizationId = organization.orElseThrow(OrganizationScopeUnavailableException::new);
    Fetched fetched = new Fetched(new HashMap<>(), new HashMap<>());
    try {
      for (int page = 0; page < MAX_PAGES; page++) {
        ParticipantPage body = page(courseCohortId, page, caller, organizationId);
        if (body == null || body.content() == null) {
          return fetched;
        }
        collect(body.content(), fetched);
        if (isLast(body, page)) {
          return fetched;
        }
      }
    } catch (RestClientResponseException exception) {
      return mapFailure(exception, courseCohortId);
    } catch (RuntimeException exception) {
      throw CatalogCodes.unavailable(COURSES_UNAVAILABLE, COURSES, exception);
    }
    LOG.warn("Participantes de la cohorte cortados en {} páginas: course_cohort_id={}",
        MAX_PAGES, courseCohortId);
    return fetched;
  }

  private static void collect(List<Participant> participants, Fetched fetched) {
    for (Participant item : participants) {
      if (item.userId() == null) {
        continue;
      }
      if (item.role() != null && !item.role().isBlank()) {
        fetched.roles().put(item.userId(), item.role());
      }
      Set<UUID> groups = item.groupIds();
      if (!groups.isEmpty()) {
        fetched.groups().put(item.userId(), groups);
      }
    }
  }

  private static boolean isLast(ParticipantPage body, int page) {
    return body.totalPages() == null
        ? body.content().size() < PAGE_SIZE
        : page + 1 >= body.totalPages();
  }

  private ParticipantPage page(
      UUID courseCohortId, int page, CallerIdentity caller, UUID organizationId) {
    // The token carries the organization; organization_id is only compared by
    // Courses against the header the Gateway writes from the token claim.
    return client
        .get()
        .uri(uri -> {
          uri.path("/api/course/course-cohorts/{courseCohortId}/participants")
              .queryParam("page", page).queryParam("size", PAGE_SIZE);
          uri.queryParam(CourseCallOrganization.ORGANIZATION_PARAM, organizationId);
          return uri.build(courseCohortId);
        })
        .headers(headers -> propagateCorrelation(headers, caller, organizationId))
        .accept(MediaType.APPLICATION_JSON)
        .retrieve()
        .body(ParticipantPage.class);
  }

  private static Fetched mapFailure(
      RestClientResponseException exception, UUID courseCohortId) {
    int status = exception.getStatusCode().value();
    if (status == HttpStatus.NOT_FOUND.value()) {
      // Cursos solo lista cohortes activas: una archivada o inexistente queda
      // sin roles, y su consumo histórico fuera de ambas pestañas.
      return new Fetched(Map.of(), Map.of());
    }
    if (status == HttpStatus.UNAUTHORIZED.value() || status == HttpStatus.FORBIDDEN.value()) {
      // Courses rechazó al servicio: es de configuración, no del administrador.
      LOG.warn("Courses rechazó al servicio al listar participantes: status={}", status);
      throw CatalogCodes.badGateway("Courses no autorizó al servicio", COURSES, exception)
          .withHttpStatus(HttpStatus.SERVICE_UNAVAILABLE.value());
    }
    LOG.warn("Courses falló al listar participantes: status={} course_cohort_id={}",
        status, courseCohortId);
    throw CatalogCodes.unavailable(COURSES_UNAVAILABLE, COURSES, exception);
  }

  private void propagateCorrelation(
      MultiValueMap<String, String> headers, CallerIdentity caller, UUID organizationId) {
    headers.set(HttpHeaders.AUTHORIZATION, "Bearer " + bearerToken.forCourses(organizationId));
    headers.set(
        "X-Request-Id",
        caller != null && caller.requestId() != null
            ? caller.requestId()
            : UUID.randomUUID().toString());
    if (caller != null && caller.traceparent() != null && !caller.traceparent().isBlank()) {
      headers.set("traceparent", caller.traceparent());
    }
  }

  /** @param roles rol de cada usuario de la cohorte, inmutable
   * @param groups grupos de cada usuario que tiene alguno, inmutable
   * @param expiresAt instante desde el que hay que volver a leerlo */
  private record CachedRoster(Map<UUID, String> roles, Map<UUID, Set<UUID>> groups, Instant expiresAt) { }

  /** @param roles rol de cada usuario leído
   * @param groups grupos de cada usuario leído */
  private record Fetched(Map<UUID, String> roles, Map<UUID, Set<UUID>> groups) { }

  /** Página de participantes; el resto de los campos se ignora.
   * @param content participantes de la página
   * @param totalPages páginas totales */
  @JsonIgnoreProperties(ignoreUnknown = true)
  private record ParticipantPage(
      List<Participant> content, @JsonProperty("total_pages") Integer totalPages) { }

  /** Solo usuario, rol y grupos: nombre, email y demás datos personales se
   * ignoran.
   * @param userId usuario; ausente si el participante aún no tiene cuenta
   * @param role rol en la cohorte
   * @param groupId grupo principal, o {@code null}
   * @param groups todos sus grupos, o {@code null} */
  @JsonIgnoreProperties(ignoreUnknown = true)
  private record Participant(@JsonProperty("user_id") UUID userId, String role,
      @JsonProperty("group_id") UUID groupId, List<Group> groups) {
    /** @return ids de sus grupos, sin repetir */
    Set<UUID> groupIds() {
      Set<UUID> ids = new HashSet<>();
      if (groupId != null) {
        ids.add(groupId);
      }
      if (groups != null) {
        groups.stream().map(Group::id).filter(Objects::nonNull).forEach(ids::add);
      }
      return Set.copyOf(ids);
    }
  }

  /** @param id grupo de la cohorte */
  @JsonIgnoreProperties(ignoreUnknown = true)
  private record Group(UUID id) { }
}

package ar.edu.utn.frc.tup.piv.llm.adapter.out.http;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseRosterPort;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.locks.ReentrantLock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * Lee como servicio los participantes de una cohorte en Cursos, por el Gateway:
 * {@code GET /api/course/course-cohorts/{id}/participants} (rol MS y scope
 * {@code course.enrollment.read}, el mismo de la consulta de membresía). Solo
 * conserva usuario y rol. Cachea el roster unos segundos, con una sola lectura
 * en vuelo por cohorte.
 */
@Component
public class GatewayCoursesRosterClient implements CourseRosterPort {
  /** Vigencia por defecto del roster cacheado, en segundos. */
  private static final long DEFAULT_TTL_SECONDS = 30;
  /** Timeout de conexión y de lectura por defecto, en milisegundos. */
  private static final long DEFAULT_TIMEOUT_MS = 5000;
  /** Rol de alumnos devuelto por Cursos. */
  private static final String STUDENT_ROLE = "STUDENT";
  /** Tope de cohortes en la caché; al llegar se desalojan entradas. */
  private static final int MAX_CACHED_COHORTS = 1000;
  /** Cantidad de candados: cohortes distintas pueden compartir uno. */
  private static final int LOCK_STRIPES = 64;

  /** Transporte HTTP al padrón de Cursos. */
  private final CoursesRosterHttp transport;
  /** Vigencia del roster cacheado. */
  private final Duration ttl;
  /** Reloj inyectable, para probar el vencimiento. */
  private final Clock clock;
  /** Último roster leído por cohorte; una falla de Cursos no se cachea. */
  private final ConcurrentMap<UUID, CachedRoster> cache = new ConcurrentHashMap<>();
  /** Candados que dejan una sola lectura en vuelo por cohorte. */
  private final ReentrantLock[] locks = new ReentrantLock[LOCK_STRIPES];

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
    RestClient client = builder
        .baseUrl(gatewayBaseUrl)
        .requestFactory(bounded(Duration.ofMillis(timeoutMs)))
        .build();
    this.ttl = Duration.ofSeconds(ttlSeconds);
    this.clock = clockParam;
    for (int i = 0; i < LOCK_STRIPES; i++) {
      locks[i] = new ReentrantLock();
    }
    this.transport = new CoursesRosterHttp(client, bearerTokenParam, callOrganizationParam);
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
  public Map<UUID, String> reportRoles(UUID course, CallerIdentity caller) {
    var current = roster(course, caller);
    requireComplete(current.complete());
    return current.roles();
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
      var fetched = transport.fetch(courseCohortId, caller, false);
      CachedRoster roster = new CachedRoster(Map.copyOf(fetched.roles()), Map.copyOf(fetched.groups()),
          clock.instant().plus(ttl), fetched.complete());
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

  /** {@inheritDoc} */
  @Override
  public Map<UUID, String> memberNames(UUID course, CallerIdentity caller) {
    var names = new HashMap<UUID, String>();
    var fetched = transport.fetch(course, caller, true);
    requireComplete(fetched.complete());
    fetched.directory().forEach((id, participant) -> {
      if (participant.fullName() != null && !participant.fullName().isBlank()) {
        names.put(id, participant.fullName().trim());
      }
    });
    return names;
  }

  /** {@inheritDoc} */
  @Override
  public Map<UUID, CourseRosterPort.Student> students(UUID course, CallerIdentity caller) {
    var students = new HashMap<UUID, CourseRosterPort.Student>();
    var fetched = transport.fetch(course, caller, true);
    requireComplete(fetched.complete());
    fetched.directory().forEach((id, participant) -> {
      if (STUDENT_ROLE.equals(participant.role())) {
        String name = participant.fullName() == null ? "" : participant.fullName().trim();
        students.put(id, new CourseRosterPort.Student(name, "VALIDATED".equals(participant.status())));
      }
    });
    return students;
  }

  /** {@inheritDoc} */
  @Override
  public String courseName(UUID course, CallerIdentity caller) {
    return transport.courseName(course, caller);
  }

  private static void requireComplete(boolean complete) {
    if (!complete) {
      throw CatalogCodes.unavailable("Courses no devolvió el padrón completo", CoursesRosterHttp.COURSES, null);
    }
  }

  /** @param roles rol de cada usuario de la cohorte, inmutable
   * @param groups grupos de cada usuario que tiene alguno, inmutable
   * @param expiresAt instante desde el que hay que volver a leerlo
   * @param complete si se recibieron todas las páginas */
  private record CachedRoster(
      Map<UUID, String> roles, Map<UUID, Set<UUID>> groups, Instant expiresAt, boolean complete) { }

}

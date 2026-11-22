package ar.edu.utn.frc.tup.piv.llm.adapter.out.http;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext.OrganizationScopeUnavailableException;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/** Transporte hacia el padrón y los datos de cohortes de Cursos. */
final class CoursesRosterHttp {
  /** No registra cuerpos ni credenciales. */
  private static final Logger LOG = LoggerFactory.getLogger(CoursesRosterHttp.class);
  /** Tamaño de página aceptado por Cursos. */
  private static final int PAGE_SIZE = 100;
  /** Tope anterior de los consumidores de roles y grupos. */
  private static final int LEGACY_MAX_PAGES = 100;
  /** Segundos de presupuesto de lectura completa, también para cohortes grandes. */
  private static final int REPORT_BUDGET_SECONDS = 20;
  /** Presupuesto de lectura completa, también para cohortes grandes. */
  private static final long REPORT_BUDGET_NANOS = Duration.ofSeconds(REPORT_BUDGET_SECONDS).toNanos();
  /** Identificador de la dependencia en errores. */
  static final String COURSES = "courses";
  /** Mensaje de indisponibilidad de la dependencia. */
  private static final String COURSES_UNAVAILABLE = "Courses no está disponible";

  /** Cliente acotado hacia el Gateway. */
  private final RestClient client;
  /** Comparte las conexiones entre páginas, sin enviar el token en redirecciones. */
  private final HttpClient httpClient;
  /** Límite habitual de una petición a Cursos. */
  private final Duration requestTimeout;
  /** Token M2M con alcance de matrículas de Cursos. */
  private final OrganizationServiceToken bearerToken;
  /** Organización confiable de la cohorte. */
  private final CourseCallOrganization callOrganization;

  /** @param builder builder del cliente para el Gateway
   * @param gatewayBaseUrl URL base del Gateway
   * @param tokenParam proveedor de token M2M
   * @param organizationParam resolución de la organización
   * @param timeout límite habitual de conexión y lectura */
  CoursesRosterHttp(RestClient.Builder builder, String gatewayBaseUrl, OrganizationServiceToken tokenParam,
      CourseCallOrganization organizationParam, Duration timeout) {
    requestTimeout = timeout;
    httpClient = HttpClient.newBuilder()
        .followRedirects(HttpClient.Redirect.NEVER)
        .connectTimeout(timeout)
        .build();
    client = builder.baseUrl(gatewayBaseUrl).requestFactory(requestFactory(timeout)).build();
    bearerToken = tokenParam;
    callOrganization = organizationParam;
  }

  private JdkClientHttpRequestFactory requestFactory(Duration timeout) {
    JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
    factory.setReadTimeout(timeout);
    return factory;
  }

  /** @param scope cohorte y organización autorizadas
   * @param caller identidad para correlación
   * @return datos de la cohorte, o null si Cursos ya no la encuentra */
  CohortDetails cohort(ReadScope scope, CallerIdentity caller) {
    UUID course = scope.course();
    UUID organizationId = scope.organization();
    try {
      return client.get()
          .uri(uri -> uri.path("/api/course/course-cohorts/{courseCohortId}")
              .queryParam(CourseCallOrganization.ORGANIZATION_PARAM, organizationId).build(course))
          .headers(headers -> propagateCorrelation(headers, caller, bearerToken.forCourses(organizationId)))
          .accept(MediaType.APPLICATION_JSON)
          .retrieve().body(CohortDetails.class);
    } catch (RestClientResponseException exception) {
      mapFailure(exception, course);
      return null;
    } catch (RuntimeException exception) {
      throw CatalogCodes.unavailable(COURSES_UNAVAILABLE, COURSES, exception);
    }
  }

  /** @param courseCohortId cohorte autorizada
   * @return organización confiable que viajará con la consulta */
  ReadScope scope(UUID courseCohortId) {
    Optional<UUID> organization;
    try {
      organization = callOrganization.forCourse(courseCohortId);
    } catch (RuntimeException exception) {
      throw CatalogCodes.unavailable(COURSES_UNAVAILABLE, COURSES, exception);
    }
    return new ReadScope(courseCohortId, organization.orElseThrow(OrganizationScopeUnavailableException::new));
  }

  /** @param scope cohorte y organización autorizadas
   * @param caller identidad para correlación
   * @param includeNames conserva nombres durante esta consulta
   * @param completeRead sigue el padrón completo dentro del presupuesto
   * @return padrón y estado de completitud */
  Fetched fetch(ReadScope scope, CallerIdentity caller, boolean includeNames, boolean completeRead) {
    Fetched fetched = new Fetched(new HashMap<>(), new HashMap<>(), new ArrayList<>(), true);
    int pageLimit = completeRead ? Integer.MAX_VALUE : LEGACY_MAX_PAGES;
    long deadline = System.nanoTime() + REPORT_BUDGET_NANOS;
    try {
      return fetchPages(scope, caller, includeNames, completeRead, fetched, pageLimit, deadline);
    } catch (RestClientResponseException exception) {
      return mapFailure(exception, scope.course());
    } catch (RuntimeException exception) {
      throw CatalogCodes.unavailable(COURSES_UNAVAILABLE, COURSES, exception);
    }
  }

  private Fetched fetchPages(ReadScope scope, CallerIdentity caller, boolean includeNames, boolean completeRead,
      Fetched fetched, int pageLimit, long deadline) {
    for (int index = 0; index < pageLimit; index++) {
      String token = bearerToken.forCourses(scope.organization());
      long remaining = completeRead ? deadline - System.nanoTime() : requestTimeout.toNanos();
      if (remaining <= 0) {
        break;
      }
      ParticipantPage body = page(scope, index, caller, token, remaining);
      if (completeRead && deadline - System.nanoTime() <= 0) {
        break;
      }
      if (!matchesPage(body, index, completeRead)) {
        return fetched.incomplete();
      }
      collect(body.content(), fetched, includeNames);
      if (isLast(body, index)) {
        return fetched;
      }
    }
    LOG.warn("Lectura de participantes incompleta: course_cohort_id={}", scope.course());
    return fetched.incomplete();
  }

  private static boolean matchesPage(ParticipantPage body, int requested, boolean completeRead) {
    return body != null && body.content() != null
        && (!completeRead || body.page() == null || body.page() == requested)
        && (!completeRead || !body.content().isEmpty() || isLast(body, requested));
  }

  private static void collect(List<Participant> participants, Fetched fetched, boolean includeNames) {
    for (Participant item : participants) {
      if (item.userId() == null) {
        continue;
      }
      if (item.role() != null && !item.role().isBlank()) {
        fetched.roles().put(item.userId(), item.role());
      }
      if (includeNames) {
        fetched.directory().add(item);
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
      ReadScope scope, int page, CallerIdentity caller, String token, long remainingNanos) {
    RestClient pageClient = remainingNanos < requestTimeout.toNanos()
        ? client.mutate().requestFactory(requestFactory(Duration.ofNanos(remainingNanos))).build()
        : client;
    // Cursos compara la organización con la cabecera que el Gateway deriva del token.
    return pageClient
        .get()
        .uri(uri -> {
          uri.path("/api/course/course-cohorts/{courseCohortId}/participants")
              .queryParam("page", page).queryParam("size", PAGE_SIZE);
          uri.queryParam(CourseCallOrganization.ORGANIZATION_PARAM, scope.organization());
          return uri.build(scope.course());
        })
        .headers(headers -> propagateCorrelation(headers, caller, token))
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
      return new Fetched(Map.of(), Map.of(), List.of(), true);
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

  private static void propagateCorrelation(
      MultiValueMap<String, String> headers, CallerIdentity caller, String token) {
    headers.set(HttpHeaders.AUTHORIZATION, "Bearer " + token);
    headers.set(
        "X-Request-Id",
        caller != null && caller.requestId() != null
            ? caller.requestId()
            : UUID.randomUUID().toString());
    if (caller != null && caller.traceparent() != null && !caller.traceparent().isBlank()) {
      headers.set("traceparent", caller.traceparent());
    }
  }

  /** @param course identificador de cohorte
   * @param organization organización que declara la llamada a Cursos */
  record ReadScope(UUID course, UUID organization) { }

  /** @param roles rol de cada usuario leído
   * @param groups grupos de cada usuario leído
   * @param directory datos empleados para ordenar; quedan fuera de la caché
   * @param complete si se recibieron todas las páginas */
  record Fetched(
      Map<UUID, String> roles, Map<UUID, Set<UUID>> groups, List<Participant> directory, boolean complete) {
    /** @return instantánea parcial con todo lo leído hasta el fallo */
    Fetched incomplete() {
      return new Fetched(roles, groups, directory, false);
    }
  }

  /** @param courseBaseName nombre base
   * @param settings configuración que puede contener el nombre visible
   * @param status estado de la cohorte usado por membresía */
  @JsonIgnoreProperties(ignoreUnknown = true)
  record CohortDetails(@JsonProperty("course_base_name") String courseBaseName,
      JsonNode settings, String status) {
    /** @return nombre visible de la cohorte */
    String label() {
      String display = settings == null ? "" : settings.path("displayName").asText("");
      if (display.isBlank() && settings != null) {
        display = settings.path("display_name").asText("");
      }
      return display.isBlank() && courseBaseName != null ? courseBaseName : display;
    }
  }

  /** Página de participantes; el resto de los campos se ignora.
   * @param content participantes de la página
   * @param page índice opcional devuelto por Cursos
   * @param totalPages páginas totales */
  @JsonIgnoreProperties(ignoreUnknown = true)
  private record ParticipantPage(
      List<Participant> content, Integer page, @JsonProperty("total_pages") Integer totalPages) { }

  /** @param userId usuario; ausente si el participante aún no tiene cuenta
   * @param role rol en la cohorte
   * @param groupId grupo principal, o {@code null}
   * @param groups todos sus grupos, o {@code null}
   * @param fullName nombre enriquecido por Cursos, empleado durante el ordenamiento
   * @param status estado de la matrícula o asignación */
  @JsonIgnoreProperties(ignoreUnknown = true)
  record Participant(@JsonProperty("user_id") UUID userId, String role,
      @JsonProperty("group_id") UUID groupId, List<Group> groups,
      @JsonProperty("full_name") String fullName, String status) {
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

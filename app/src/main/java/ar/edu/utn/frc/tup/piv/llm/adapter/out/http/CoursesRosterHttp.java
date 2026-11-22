package ar.edu.utn.frc.tup.piv.llm.adapter.out.http;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext.OrganizationScopeUnavailableException;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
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
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/** Transporte hacia el padrón y los datos de cohortes de Cursos. */
final class CoursesRosterHttp {
  /** No registra cuerpos ni credenciales. */
  private static final Logger LOG = LoggerFactory.getLogger(CoursesRosterHttp.class);
  /** Tamaño de página aceptado por Cursos. */
  private static final int PAGE_SIZE = 100;
  /** Cota para detectar una lectura incompleta. */
  private static final int MAX_PAGES = 100;
  /** Identificador de la dependencia en errores. */
  static final String COURSES = "courses";
  /** Mensaje de indisponibilidad de la dependencia. */
  private static final String COURSES_UNAVAILABLE = "Courses no está disponible";

  /** Cliente acotado hacia el Gateway. */
  private final RestClient client;
  /** Token M2M con alcance de matrículas de Cursos. */
  private final OrganizationServiceToken bearerToken;
  /** Organización confiable de la cohorte. */
  private final CourseCallOrganization callOrganization;

  /** @param clientParam cliente HTTP
   * @param tokenParam proveedor de token M2M
   * @param organizationParam resolución de la organización */
  CoursesRosterHttp(
      RestClient clientParam, OrganizationServiceToken tokenParam, CourseCallOrganization organizationParam) {
    client = clientParam;
    bearerToken = tokenParam;
    callOrganization = organizationParam;
  }

  /** @param course cohorte autorizada
   * @param caller identidad para correlación
   * @return nombre para ordenar durante la consulta */
  String courseName(UUID course, CallerIdentity caller) {
    try {
      UUID organizationId = organizationFor(course);
      var result = client.get()
          .uri(uri -> uri.path("/api/course/course-cohorts/{courseCohortId}")
              .queryParam(CourseCallOrganization.ORGANIZATION_PARAM, organizationId).build(course))
          .headers(headers -> propagateCorrelation(headers, caller, organizationId))
          .accept(MediaType.APPLICATION_JSON)
          .retrieve().body(CohortLabel.class);
      return result == null ? "" : result.label();
    } catch (RestClientResponseException exception) {
      mapFailure(exception, course);
      return "";
    } catch (RuntimeException exception) {
      throw CatalogCodes.unavailable(COURSES_UNAVAILABLE, COURSES, exception);
    }
  }

  private UUID organizationFor(UUID course) {
    return callOrganization.forCourse(course).orElseThrow(OrganizationScopeUnavailableException::new);
  }

  /** @param courseCohortId cohorte autorizada
   * @param caller identidad para correlación
   * @param includeNames conserva nombres durante esta consulta
   * @return padrón y estado de completitud */
  Fetched fetch(UUID courseCohortId, CallerIdentity caller, boolean includeNames) {
    Optional<UUID> organization;
    try {
      organization = callOrganization.forCourse(courseCohortId);
    } catch (RuntimeException exception) {
      throw CatalogCodes.unavailable(COURSES_UNAVAILABLE, COURSES, exception);
    }
    UUID organizationId = organization.orElseThrow(OrganizationScopeUnavailableException::new);
    Fetched fetched = new Fetched(new HashMap<>(), new HashMap<>(), new HashMap<>(), true);
    try {
      for (int page = 0; page < MAX_PAGES; page++) {
        ParticipantPage body = page(courseCohortId, page, caller, organizationId);
        if (body == null || body.content() == null) {
          return fetched.incomplete();
        }
        collect(body.content(), fetched, includeNames);
        if (isLast(body, page)) {
          return fetched;
        }
      }
    } catch (RestClientResponseException exception) {
      return mapFailure(exception, courseCohortId);
    } catch (RuntimeException exception) {
      throw CatalogCodes.unavailable(COURSES_UNAVAILABLE, COURSES, exception);
    }
    LOG.warn("Participantes de la cohorte cortados en {} páginas: course_cohort_id={}", MAX_PAGES, courseCohortId);
    return fetched.incomplete();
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
        fetched.directory().put(item.userId(), item);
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
      return new Fetched(Map.of(), Map.of(), Map.of(), true);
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

  /** @param roles rol de cada usuario leído
   * @param groups grupos de cada usuario leído
   * @param directory datos empleados para ordenar; quedan fuera de la caché
   * @param complete si se recibieron todas las páginas */
  record Fetched(
      Map<UUID, String> roles, Map<UUID, Set<UUID>> groups, Map<UUID, Participant> directory, boolean complete) {
    /** @return instantánea parcial con todo lo leído hasta el fallo */
    Fetched incomplete() {
      return new Fetched(roles, groups, directory, false);
    }
  }

  /** @param courseBaseName nombre base
   * @param settings configuración que puede contener el nombre visible */
  @JsonIgnoreProperties(ignoreUnknown = true)
  private record CohortLabel(@JsonProperty("course_base_name") String courseBaseName,
      JsonNode settings) {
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
   * @param totalPages páginas totales */
  @JsonIgnoreProperties(ignoreUnknown = true)
  private record ParticipantPage(
      List<Participant> content, @JsonProperty("total_pages") Integer totalPages) { }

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

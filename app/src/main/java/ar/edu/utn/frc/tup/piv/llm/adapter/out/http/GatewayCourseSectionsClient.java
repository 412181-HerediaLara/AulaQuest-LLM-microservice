package ar.edu.utn.frc.tup.piv.llm.adapter.out.http;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseSectionsPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseServiceTokenProvider;
import ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.PublicSections;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriBuilder;

/** Lee como servicio la estructura de secciones de una cohorte en Cursos, por
 * el Gateway: {@code GET /api/course/course-cohorts/{id}/sections} (scope
 * {@code course.sections.read}), {@code .../restrictions} ({@code
 * course.restrictions.read}) y {@code .../activities} ({@code
 * course.activities.read}). */
@Component
public class GatewayCourseSectionsClient implements CourseSectionsPort {
  /** Audiencia del token: courses-service. */
  private static final String COURSE_AUDIENCE = "course-service";
  /** Scopes que pide este cliente, separados por espacio. */
  private static final String DEFAULT_SCOPES =
      "course.sections.read course.restrictions.read course.activities.read";
  /** Tope de página de Cursos para listar secciones. */
  private static final int PAGE_SIZE = 50;
  /** Secciones por llamada al lote de actividades. */
  private static final int SECTIONS_PER_BATCH = 20;
  /** Tipo de la lista de materiales de {@code /activities}. */
  private static final ParameterizedTypeReference<List<MaterialItem>> MATERIALS =
      new ParameterizedTypeReference<>() { };
  /** Tope de páginas: corta una paginación que no termina. */
  private static final int MAX_PAGES = 40;
  /** Dependencia consultada, para el error. */
  private static final String COURSES = "courses";
  /** Detalle cuando Courses no responde. */
  private static final String UNAVAILABLE = "Courses no está disponible";
  /** Timeout de conexión y de lectura por defecto, en milisegundos. */
  private static final long DEFAULT_TIMEOUT_MS = 5000;

  /** Cliente HTTP hacia courses-service, vía el API Gateway. */
  private final RestClient client;
  /** Token M2M con los scopes de lectura de secciones. */
  private final CourseServiceTokenProvider tokenProvider;
  /** Organization the M2M call states to Courses as {@code organization_id}. */
  private final CourseCallOrganization callOrganization;

  @Autowired
  GatewayCourseSectionsClient(
      RestClient.Builder builder,
      @Value("${llm.courses.base-url}") String gatewayBaseUrl,
      @Value("${app.client-id:llm-service}") String clientId,
      @Value("${app.client-secret:}") String clientSecret,
      Settings settings,
      CourseCallOrganization callOrganizationParam) {
    this(builder, gatewayBaseUrl,
        ClientCredentialsCourseServiceTokenProvider.forAudience(
            builder, settings.usersBaseUrl(), clientId, clientSecret,
            new ClientCredentialsCourseServiceTokenProvider.Target(settings.scopes(), COURSE_AUDIENCE)),
        settings.timeoutMs(),
        callOrganizationParam);
  }

  /** Configuración de la lectura de secciones.
   * @param scopes scopes del token M2M
   * @param timeoutMs timeout de conexión y de lectura, en milisegundos
   * @param usersBaseUrl URL base de Users para pedir el token */
  @Component
  record Settings(
      @Value("${llm.courses.sections-token-scope:" + DEFAULT_SCOPES + "}") String scopes,
      @Value("${llm.courses.sections-timeout-ms:5000}") long timeoutMs,
      @Value("${llm.users.base-url:http://api-gateway:8080}") String usersBaseUrl) { }

  /** @param builder builder de {@link RestClient}
   * @param gatewayBaseUrl URL base del Gateway para Cursos
   * @param tokenProviderParam proveedor del token M2M */
  public GatewayCourseSectionsClient(
      RestClient.Builder builder, String gatewayBaseUrl, CourseServiceTokenProvider tokenProviderParam) {
    this(builder, gatewayBaseUrl, tokenProviderParam, CourseCallOrganization.NONE);
  }

  /**
   * @param builder builder de {@link RestClient}
   * @param gatewayBaseUrl URL base del Gateway para Cursos
   * @param tokenProviderParam proveedor del token M2M
   * @param callOrganizationParam organization stated to Courses as {@code
   *     organization_id}
   */
  public GatewayCourseSectionsClient(
      RestClient.Builder builder, String gatewayBaseUrl, CourseServiceTokenProvider tokenProviderParam,
      CourseCallOrganization callOrganizationParam) {
    this(builder, gatewayBaseUrl, tokenProviderParam, null, callOrganizationParam);
  }

  /**
   * @param builder builder de {@link RestClient}
   * @param gatewayBaseUrl URL base del Gateway para Cursos
   * @param tokenProviderParam proveedor del token M2M
   * @param timeoutMs timeout de conexión y lectura en milisegundos
   * @param callOrganizationParam organización que se informa a Cursos
   */
  public GatewayCourseSectionsClient(
      RestClient.Builder builder, String gatewayBaseUrl, CourseServiceTokenProvider tokenProviderParam,
      long timeoutMs, CourseCallOrganization callOrganizationParam) {
    this(builder, gatewayBaseUrl, tokenProviderParam, bounded(Duration.ofMillis(timeoutMs)), callOrganizationParam);
  }

  private GatewayCourseSectionsClient(
      RestClient.Builder builder, String gatewayBaseUrl, CourseServiceTokenProvider tokenProviderParam,
      ClientHttpRequestFactory requestFactory, CourseCallOrganization callOrganizationParam) {
    RestClient.Builder configured = builder.baseUrl(gatewayBaseUrl);
    if (requestFactory != null) {
      configured = configured.requestFactory(requestFactory);
    }
    this.client = configured.build();
    this.tokenProvider = tokenProviderParam;
    this.callOrganization = callOrganizationParam;
  }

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
  public List<PublicSections.Section> sections(UUID courseCohortId) {
    try {
      return fetchSections(courseCohortId);
    } catch (RuntimeException failure) {
      throw CatalogCodes.unavailable(UNAVAILABLE, COURSES, failure);
    }
  }

  /** {@inheritDoc} */
  @Override
  public Structure structure(UUID courseCohortId) {
    try {
      return new Structure(fetchSections(courseCohortId), restrictions(courseCohortId));
    } catch (RuntimeException failure) {
      throw CatalogCodes.unavailable(UNAVAILABLE, COURSES, failure);
    }
  }

  /** {@inheritDoc} */
  @Override
  public Map<String, UUID> materialSections(UUID courseCohortId, List<UUID> sectionIds) {
    Map<String, UUID> bySection = new HashMap<>();
    try {
      Optional<UUID> organizationId = callOrganization.forCourse(courseCohortId);
      for (int from = 0; from < sectionIds.size(); from += SECTIONS_PER_BATCH) {
        List<UUID> batch = sectionIds.subList(from, Math.min(sectionIds.size(), from + SECTIONS_PER_BATCH));
        List<MaterialItem> items = client.get()
            .uri(uri -> withOrganization(uri.path("/api/course/course-cohorts/{id}/activities")
                .queryParam("sectionIds", String.join(",", batch.stream().map(UUID::toString).toList())),
                organizationId)
                .build(courseCohortId))
            .headers(this::authorize)
            .accept(MediaType.APPLICATION_JSON)
            .retrieve()
            .body(MATERIALS);
        for (MaterialItem item : items == null ? List.<MaterialItem>of() : items) {
          if (item.id() != null && item.sectionId() != null) {
            bySection.put(item.id().toString(), item.sectionId());
          }
        }
      }
    } catch (RuntimeException failure) {
      throw CatalogCodes.unavailable(UNAVAILABLE, COURSES, failure);
    }
    return bySection;
  }

  private List<PublicSections.Section> fetchSections(UUID courseCohortId) {
    List<PublicSections.Section> sections = new ArrayList<>();
    Optional<UUID> organizationId = callOrganization.forCourse(courseCohortId);
    for (int page = 0; page < MAX_PAGES; page++) {
      int current = page;
      SectionPage body = client.get()
          .uri(uri -> withOrganization(uri.path("/api/course/course-cohorts/{id}/sections")
              .queryParam("page", current).queryParam("size", PAGE_SIZE), organizationId)
              .build(courseCohortId))
          .headers(this::authorize)
          .accept(MediaType.APPLICATION_JSON)
          .retrieve()
          .body(SectionPage.class);
      if (body == null || body.content() == null) {
        break;
      }
      for (SectionItem item : body.content()) {
        sections.add(new PublicSections.Section(item.id(), item.parentId(),
            Boolean.TRUE.equals(item.visible()), !Boolean.FALSE.equals(item.active()), item.orderIndex()));
      }
      boolean lastPage = body.totalPages() == null
          ? body.content().size() < PAGE_SIZE
          : page + 1 >= body.totalPages();
      if (lastPage) {
        break;
      }
    }
    return sections;
  }

  private Map<UUID, PublicSections.Restriction> restrictions(UUID courseCohortId) {
    Optional<UUID> organizationId = callOrganization.forCourse(courseCohortId);
    CohortRestrictions body = client.get()
        .uri(uri -> withOrganization(uri.path("/api/course/course-cohorts/{id}/restrictions"), organizationId)
            .build(courseCohortId))
        .headers(this::authorize)
        .accept(MediaType.APPLICATION_JSON)
        .retrieve()
        .body(CohortRestrictions.class);
    Map<UUID, PublicSections.Restriction> bySection = new HashMap<>();
    if (body == null || body.sections() == null) {
      // Una respuesta sin `sections` no prueba que no haya restricciones: se
      // falla cerrado (PublicMaterialService deja todas las secciones
      // cerradas).
      throw CatalogCodes.unavailable("Courses no informó las restricciones", COURSES,
          new IllegalStateException("respuesta sin sections"));
    }
    for (SectionRestriction item : body.sections()) {
      if (item.sectionId() == null || item.restriction() == null) {
        continue;
      }
      bySection.put(item.sectionId(), toRestriction(item.restriction()));
    }
    return bySection;
  }

  private static PublicSections.Restriction toRestriction(Configuration restriction) {
    List<Condition> conditions = restriction.conditions() == null ? List.of() : restriction.conditions();
    return new PublicSections.Restriction(restriction.operator(), conditions.stream()
        .map(c -> new PublicSections.Condition(c.type(), c.from(), c.until())).toList());
  }

  /**
   * A service token carries no organization: Courses needs organization_id or
   * answers 404.
   * @param uri request URI being built
   * @param organizationId organization to state, if known
   * @return the same builder, with {@code organization_id} when known
   */
  private static UriBuilder withOrganization(UriBuilder uri, Optional<UUID> organizationId) {
    organizationId.ifPresent(id -> uri.queryParam(CourseCallOrganization.ORGANIZATION_PARAM, id));
    return uri;
  }

  private void authorize(MultiValueMap<String, String> headers) {
    headers.set(HttpHeaders.AUTHORIZATION, "Bearer " + tokenProvider.getAccessToken());
    String requestId = MDC.get(TraceContext.REQUEST_ID_MDC_KEY);
    headers.set("X-Request-Id",
        requestId != null && !requestId.isBlank() ? requestId : UUID.randomUUID().toString());
    String traceparent = MDC.get(TraceContext.TRACEPARENT_MDC_KEY);
    if (traceparent != null && !traceparent.isBlank()) {
      headers.set("traceparent", traceparent);
    }
  }

  /** @param content secciones de la página
   * @param totalPages páginas totales */
  @JsonIgnoreProperties(ignoreUnknown = true)
  private record SectionPage(List<SectionItem> content, @JsonProperty("total_pages") Integer totalPages) { }

  /** @param id sección
   * @param parentId padre, si es subsección
   * @param visible visibilidad para alumnos
   * @param active si no está dada de baja
   * @param orderIndex posición u orden relativo */
  @JsonIgnoreProperties(ignoreUnknown = true)
  private record SectionItem(UUID id, @JsonProperty("parent_section_id") UUID parentId,
      @JsonProperty("is_visible") Boolean visible, @JsonProperty("is_active") Boolean active,
      @JsonProperty("order_index") Integer orderIndex) { }

  /** @param sections restricciones por sección */
  @JsonIgnoreProperties(ignoreUnknown = true)
  private record CohortRestrictions(List<SectionRestriction> sections) { }

  /** @param sectionId sección
   * @param restriction su configuración */
  @JsonIgnoreProperties(ignoreUnknown = true)
  private record SectionRestriction(
      @JsonProperty("course_section_id") UUID sectionId, Configuration restriction) { }

  /** @param operator ALL o ANY; cualquier otro valor cierra la sección
   * @param conditions condiciones */
  @JsonIgnoreProperties(ignoreUnknown = true)
  private record Configuration(String operator, List<Condition> conditions) { }

  /** @param type tipo de condición
   * @param from apertura
   * @param until cierre */
  @JsonIgnoreProperties(ignoreUnknown = true)
  private record Condition(String type, Instant from, Instant until) { }

  /** @param id material de Cursos
   * @param sectionId su sección */
  @JsonIgnoreProperties(ignoreUnknown = true)
  private record MaterialItem(UUID id, @JsonProperty("course_section_id") UUID sectionId) { }
}

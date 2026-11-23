package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;

import ar.edu.utn.frc.tup.p4.authz.RequirePermission;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GatewayUserSupport;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.HumanPrincipalSupport;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookPdfSettingsPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookCourseSettingsService;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookPdfSettingsService;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Límites del resumen en PDF del cuaderno (SDD 22, D14 y Q11): el docente los
 * fija en su curso con cualquier key (con la de la institución, solo para
 * restringir) y el ADMIN para la organización. Van aparte de {@code /settings}
 * porque se editan con otra regla que el resto de la sección. */
@RestController
public class NotebookPdfSettingsController {
  /** Permiso de lectura de la configuración del curso. */
  private static final String COURSE_READ = "llm.course-agent.read";
  /** Permiso de escritura de la configuración del curso. */
  private static final String COURSE_WRITE = "llm.course-agent.write";
  /** Campo del interruptor del PDF. */
  private static final String PDF_ENABLED = "pdf_enabled";
  /** Campo de las hojas máximas. */
  private static final String PDF_MAX_PAGES = "pdf_max_pages";
  /** Campo del tope de archivos. */
  private static final String MAX_FILES = "max_files";
  /** Campo de la bandera del servicio. */
  private static final String SERVICE_ENABLED = "service_enabled";
  /** Campo de la guarda técnica de hojas. */
  private static final String TECHNICAL_MAX_PAGES = "technical_max_pages";

  /** Límites del PDF. */
  private final NotebookPdfSettingsService settings;
  /** Autorización base para servicios. */
  private final GoldenSetAuthorization authorization;
  /** Docente del curso. */
  private final CourseAuthorization courses;
  /** Organización del pedido. */
  private final OrganizationScopeContext organizations;

  /** @param settingsParam límites del PDF
   * @param authorizationParam autorización base
   * @param coursesParam autorización de docente del curso
   * @param organizationsParam organización del pedido */
  public NotebookPdfSettingsController(NotebookPdfSettingsService settingsParam,
      GoldenSetAuthorization authorizationParam, CourseAuthorization coursesParam,
      OrganizationScopeContext organizationsParam) {
    this.settings = settingsParam;
    this.authorization = authorizationParam;
    this.courses = coursesParam;
    this.organizations = organizationsParam;
  }

  /** @param courseId curso
   * @return lo fijado, lo que rige y lo de la organización */
  @RequirePermission(value = COURSE_READ, legacyRoles = {GESTOR_ROLE, PROFESSOR_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @GetMapping("${app.api.private-path}/courses/{courseId}/agent/notebook/settings/pdf")
  public CourseView course(@PathVariable UUID courseId) {
    GatewayUserSupport.requireHumanAccount();
    courses.requireCourseManager(courseId, authorization::require);
    return CourseView.of(settings.view(courseId), settings.limits());
  }

  /** Reemplaza lo fijado: un campo ausente o en {@code null} toma lo de la
   * organización.
   * @param courseId curso
   * @param request lo nuevo
   * @return cómo queda */
  @RequirePermission(value = COURSE_WRITE, legacyRoles = {GESTOR_ROLE, PROFESSOR_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PutMapping("${app.api.private-path}/courses/{courseId}/agent/notebook/settings/pdf")
  public CourseView updateCourse(@PathVariable UUID courseId, @RequestBody CourseChange request) {
    GatewayUserSupport.requireHumanAccount();
    var actor = courses.requireCourseEditor(courseId, authorization::require);
    // max_files también se fija desde /settings: si no viene, se conserva lo guardado.
    if (request.maxFiles() == null) {
      return CourseView.of(settings.updateKeepingFiles(courseId, request.pdfEnabled(), request.pdfMaxPages(),
          actor.delegatedUserId()), settings.limits());
    }
    var change = new NotebookPdfSettingsPort.Course(request.pdfEnabled(), request.pdfMaxPages(),
        maxFilesOf(request.maxFiles()));
    return CourseView.of(settings.update(courseId, change, actor.delegatedUserId()), settings.limits());
  }

  // Un null explícito toma lo de la organización; cualquier otra cosa que no sea
  // un entero es un pedido inválido.
  private static Integer maxFilesOf(JsonNode value) {
    if (value.isNull()) {
      return null;
    }
    if (!value.canConvertToInt() || !value.isIntegralNumber()) {
      throw CatalogCodes.unprocessable("max_files tiene que ser un número entero", MAX_FILES,
          CatalogCodes.VALIDATION_OUT_OF_RANGE, Map.of("min", 1));
    }
    return value.intValue();
  }

  /** @return lo de la organización */
  @RequirePermission(value = "llm.catalog.read", legacyRoles = {ADMIN_ROLE})
  @GetMapping("${app.api.private-path}/admin/notebook/settings/pdf")
  public PlatformView platform() {
    HumanPrincipalSupport.requireUser();
    UUID organization = organizations.requireOrganizationId();
    return platformView(organization, settings.platform(organization));
  }

  private PlatformView platformView(UUID organization, NotebookPdfSettingsPort.Platform platform) {
    return PlatformView.of(platform, settings.limits(), settings.platformSaved(organization));
  }

  /** @param request lo nuevo, completo
   * @return cómo queda */
  @RequirePermission(value = "llm.catalog.write", legacyRoles = {ADMIN_ROLE})
  @PutMapping("${app.api.private-path}/admin/notebook/settings/pdf")
  public PlatformView updatePlatform(@RequestBody PlatformChange request) {
    UUID actor = HumanPrincipalSupport.requireUser().delegatedUserId();
    if (request.pdfEnabled() == null || request.pdfMaxPages() == null) {
      throw CatalogCodes.unprocessable("pdf_enabled y pdf_max_pages son obligatorios",
          request.pdfEnabled() == null ? PDF_ENABLED : PDF_MAX_PAGES, CatalogCodes.VALIDATION_REQUIRED, Map.of());
    }
    var change = new NotebookPdfSettingsPort.Platform(request.pdfEnabled(), request.pdfMaxPages());
    UUID organization = organizations.requireOrganizationId();
    return platformView(organization, settings.updatePlatform(organization, change, actor));
  }

  /** Lo que pide cambiar el docente.
   * @param pdfEnabled si se puede crear PDF, o {@code null}
   * @param pdfMaxPages hojas máximas, o {@code null}
   * @param maxFiles {@code null} si no vino (conserva lo guardado),
   *     null de JSON para lo de la organización, o el tope */
  public record CourseChange(@JsonProperty(PDF_ENABLED) Boolean pdfEnabled,
      @JsonProperty(PDF_MAX_PAGES) Integer pdfMaxPages, @JsonProperty(MAX_FILES) JsonNode maxFiles) { }

  /** Lo que fijó el docente o lo que rige.
   * @param pdfEnabled si se puede crear PDF, o {@code null} para lo de la
   *     organización
   * @param pdfMaxPages hojas máximas, o {@code null}
   * @param maxFiles archivos por alumno, o {@code null} */
  public record CourseRequest(@JsonProperty(PDF_ENABLED) Boolean pdfEnabled,
      @JsonProperty(PDF_MAX_PAGES) Integer pdfMaxPages, @JsonProperty(MAX_FILES) Integer maxFiles) { }

  /** Lo que pide el ADMIN; los campos de solo lectura de la vista se ignoran.
   * @param pdfEnabled si se puede crear PDF
   * @param pdfMaxPages hojas máximas por PDF */
  public record PlatformChange(@JsonProperty(PDF_ENABLED) Boolean pdfEnabled,
      @JsonProperty(PDF_MAX_PAGES) Integer pdfMaxPages) { }

  // Lo de la organización.
  // - pdfEnabled, pdfMaxPages: lo que fijó el ADMIN
  // - serviceEnabled, technicalMaxPages: lo técnico, solo lectura
  // - updatedAt, updatedBy: último guardado de la fila, que comparte con
  //   el resto del cuaderno; null si la organización no guardó nada
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record PlatformView(@JsonProperty(PDF_ENABLED) boolean pdfEnabled,
      @JsonProperty(PDF_MAX_PAGES) int pdfMaxPages, @JsonProperty(SERVICE_ENABLED) boolean serviceEnabled,
      @JsonProperty(TECHNICAL_MAX_PAGES) int technicalMaxPages, @JsonProperty("updated_at") Instant updatedAt,
      @JsonProperty("updated_by") UUID updatedBy) {
    static PlatformView of(NotebookPdfSettingsPort.Platform platform, NotebookPdfSettingsService.Limits limits,
        Optional<NotebookPdfSettingsPort.Saved> saved) {
      return new PlatformView(platform.pdfEnabled(), platform.pdfMaxPages(), limits.serviceEnabled(),
          limits.technicalMaxPages(), saved.map(NotebookPdfSettingsPort.Saved::updatedAt).orElse(null),
          saved.map(NotebookPdfSettingsPort.Saved::updatedBy).orElse(null));
    }
  }

  // Lo que ve el docente.
  // - stored: lo que fijó; null en cada campo que toma lo de la organización
  // - effective: lo que rige para sus alumnos
  // - organization: lo de la organización
  // - access: con qué key responde y si puede cambiarlo
  // - service: lo técnico, solo lectura
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record CourseView(CourseRequest stored, CourseRequest effective, OrganizationView organization,
      @JsonUnwrapped AccessView access, @JsonUnwrapped ServiceView service) {
    static CourseView of(NotebookPdfSettingsService.CourseView view, NotebookPdfSettingsService.Limits limits) {
      var stored = view.stored();
      var key = view.answersWith();
      return new CourseView(new CourseRequest(stored.pdfEnabled(), stored.pdfMaxPages(), stored.maxFiles()),
          new CourseRequest(view.effective().enabled(), view.effective().maxPages(), view.maxFiles()),
          new OrganizationView(view.organization().pdfEnabled(), view.organization().pdfMaxPages(),
              view.organizationMaxFiles()),
          new AccessView(key.name(), view.editable(), key == NotebookCourseSettingsService.CourseKey.INSTITUTION),
          new ServiceView(limits.serviceEnabled(), limits.technicalMaxPages()));
    }
  }

  /** Con qué key responde el curso y si el docente puede cambiarlo.
   * @param answersWith TEACHER, INSTITUTION o CUT
   * @param editable si lo puede cambiar
   * @param restrictOnly si solo puede bajar (responde la key de la institución) */
  public record AccessView(@JsonProperty("answers_with") String answersWith, boolean editable,
      @JsonProperty("restrict_only") boolean restrictOnly) { }

  /** Lo técnico del servicio, que no cambia ni el ADMIN ni el docente.
   * @param serviceEnabled si el PDF existe en el servicio
   * @param technicalMaxPages hojas máximas de cualquier PDF */
  public record ServiceView(@JsonProperty(SERVICE_ENABLED) boolean serviceEnabled,
      @JsonProperty(TECHNICAL_MAX_PAGES) int technicalMaxPages) { }

  /** Lo de la organización que ve el docente.
   * @param pdfEnabled si se puede crear PDF
   * @param pdfMaxPages hojas máximas por PDF
   * @param maxFiles archivos por alumno */
  public record OrganizationView(@JsonProperty(PDF_ENABLED) boolean pdfEnabled,
      @JsonProperty(PDF_MAX_PAGES) int pdfMaxPages, @JsonProperty(MAX_FILES) int maxFiles) { }
}

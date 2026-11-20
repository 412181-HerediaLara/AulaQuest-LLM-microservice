package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GatewayUserSupport;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookCourseSettingsService;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookCourseSettingsService.CourseSettings;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.InteractionPeriod;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookCoursePolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookFileLimits;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Lo que fija el docente del cuaderno de su curso: tamaño por archivo,
 * cantidad de archivos y límite de interacciones por período. Lo ven los
 * docentes del curso y lo cambia quien puede editarlo. */
@RestController
@RequestMapping("${app.api.private-path}/courses/{courseId}/agent/notebook/settings")
public class NotebookCourseSettingsController {
  /** Permiso de lectura de la configuración del curso. */
  private static final String READ = "llm.course-agent.read";
  /** Permiso de escritura de la configuración del curso. */
  private static final String WRITE = "llm.course-agent.write";

  /** Lo fijado por curso. */
  private final NotebookCourseSettingsService settings;
  /** Autorización base para servicios. */
  private final GoldenSetAuthorization authorization;
  /** Docente del curso. */
  private final CourseAuthorization courses;

  /** @param settingsParam lo fijado por curso
   * @param authorizationParam autorización base
   * @param coursesParam autorización de docente del curso */
  public NotebookCourseSettingsController(NotebookCourseSettingsService settingsParam,
      GoldenSetAuthorization authorizationParam, CourseAuthorization coursesParam) {
    this.settings = settingsParam;
    this.authorization = authorizationParam;
    this.courses = coursesParam;
  }

  /** @param courseId curso
   * @return lo fijado, lo que rige, los defaults y los techos */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = READ, legacyRoles = {GESTOR_ROLE, PROFESSOR_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @GetMapping
  public SettingsView get(@PathVariable UUID courseId) {
    GatewayUserSupport.requireHumanAccount();
    courses.requireCourseManager(courseId, authorization::require);
    return SettingsView.of(settings.view(courseId));
  }

  /** Un campo que no viene se conserva; uno en {@code null} vuelve al default.
   * @param courseId curso
   * @param request lo que cambia
   * @return cómo queda */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = WRITE, legacyRoles = {GESTOR_ROLE, PROFESSOR_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PutMapping
  public SettingsView put(@PathVariable UUID courseId, @RequestBody JsonNode request) {
    GatewayUserSupport.requireHumanAccount();
    var actor = courses.requireCourseEditor(courseId, authorization::require);
    var patch = NotebookSettingsChange.parse(request);
    return SettingsView.of(settings.patch(courseId, patch, actor.delegatedUserId()));
  }

  /** @param courseId curso que vuelve a los defaults
   * @return 204 */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = WRITE, legacyRoles = {GESTOR_ROLE, PROFESSOR_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @DeleteMapping
  public ResponseEntity<Void> reset(@PathVariable UUID courseId) {
    GatewayUserSupport.requireHumanAccount();
    courses.requireCourseEditor(courseId, authorization::require);
    settings.reset(courseId);
    return ResponseEntity.noContent().build();
  }

  /** @param maxFileMb tope por archivo en MB
   * @param maxFiles cantidad de archivos
   * @param interactionLimit interacciones por período
   * @param interactionPeriod cada cuánto se restablecen */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record Values(@JsonProperty("max_file_mb") Long maxFileMb, @JsonProperty("max_files") Integer maxFiles,
      @JsonProperty("interaction_limit") Integer interactionLimit,
      @JsonProperty("interaction_period") String interactionPeriod) {
    static Values of(NotebookCoursePolicy policy) {
      return new Values(policy.files().maxFileMb(), policy.files().maxFiles(), policy.interactions().limit(),
          policy.interactions().period().name());
    }

    static Values ofStored(NotebookCoursePolicy.Overrides stored) {
      if (stored == null) {
        return new Values(null, null, null, null);
      }
      Long bytes = stored.files().maxFileBytes();
      var period = stored.interactions().period();
      return new Values(bytes == null ? null : bytes / NotebookFileLimits.BYTES_PER_MB, stored.files().maxFiles(),
          stored.interactions().limit(), period == null ? null : period.name());
    }
  }

  /** @param maxFileMb tope por archivo en MB
   * @param maxFiles cantidad de archivos
   * @param interactionLimit techo de interacciones del período que rige
   * @param interactionLimits techo de interacciones de cada período */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record CeilingsView(@JsonProperty("max_file_mb") long maxFileMb, @JsonProperty("max_files") int maxFiles,
      @JsonProperty("interaction_limit") int interactionLimit,
      @JsonProperty("interaction_limits") Map<String, Integer> interactionLimits) {
    static CeilingsView of(CourseSettings view) {
      var ceilings = view.ceilings();
      return new CeilingsView(ceilings.files().maxFileMb(), ceilings.files().maxFiles(),
          ceilings.interactions().get(view.effective().interactions().period()), byName(ceilings.interactions()));
    }
  }

  static Map<String, Integer> byName(Map<InteractionPeriod, Integer> values) {
    var byPeriod = new TreeMap<String, Integer>();
    values.forEach((period, limit) -> byPeriod.put(period.name(), limit));
    return byPeriod;
  }

  /** @param values lo que rige sin nada fijado
   * @param interactionLimits límite por defecto de cada período */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record DefaultsView(@JsonUnwrapped Values values,
      @JsonProperty("interaction_limits") Map<String, Integer> interactionLimits) { }

  /** @param configured lo fijado; un campo en null usa el default
   * @param effective lo que rige para los alumnos
   * @param defaults lo que rige sin nada fijado
   * @param ceilings lo más alto que se puede fijar
   * @param updatedAt último cambio, o null si nunca se fijó
   * @param updatedBy quién lo fijó */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record SettingsView(@JsonUnwrapped Values configured, Values effective, DefaultsView defaults,
      CeilingsView ceilings, @JsonProperty("updated_at") OffsetDateTime updatedAt,
      @JsonProperty("updated_by") UUID updatedBy) {
    static SettingsView of(CourseSettings view) {
      var stored = view.stored();
      return new SettingsView(Values.ofStored(stored == null ? null : stored.overrides()),
          Values.of(view.effective()),
          new DefaultsView(Values.of(view.defaults()), byName(view.ceilings().interactionDefaults())),
          CeilingsView.of(view),
          stored == null ? null : stored.updatedAt(), stored == null ? null : stored.updatedBy());
    }
  }
}

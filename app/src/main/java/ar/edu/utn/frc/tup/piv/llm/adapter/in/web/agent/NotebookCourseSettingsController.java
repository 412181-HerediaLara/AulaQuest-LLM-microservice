package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GatewayUserSupport;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookCourseSettingsService;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookCourseSettingsService.CourseSettings;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.InteractionPeriod;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookCoursePolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookFileLimits;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.time.OffsetDateTime;
import java.util.Locale;
import java.util.Map;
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

  /** @param courseId curso
   * @param request lo nuevo; un {@code null} vuelve al default
   * @return cómo queda */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = WRITE, legacyRoles = {GESTOR_ROLE, PROFESSOR_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PutMapping
  public SettingsView put(@PathVariable UUID courseId, @RequestBody Change request) {
    GatewayUserSupport.requireHumanAccount();
    var actor = courses.requireCourseEditor(courseId, authorization::require);
    Long bytes = request.maxFileMb() == null ? null : request.maxFileMb() * NotebookFileLimits.BYTES_PER_MB;
    var change = new NotebookCourseSettingsService.Change(bytes, request.maxFiles(), request.interactionLimit(),
        period(request.interactionPeriod()));
    return SettingsView.of(settings.update(courseId, change, actor.delegatedUserId()));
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

  private static InteractionPeriod period(String value) {
    if (value == null) {
      return null;
    }
    try {
      return InteractionPeriod.valueOf(value.strip().toUpperCase(Locale.ROOT));
    } catch (IllegalArgumentException unknown) {
      throw CatalogCodes.unprocessable("El período tiene que ser DAILY, WEEKLY o MONTHLY", "interaction_period",
          CatalogCodes.VALIDATION_OUT_OF_RANGE, Map.of("allowed", "DAILY,WEEKLY,MONTHLY"), unknown);
    }
  }

  /** @param maxFileMb tope por archivo en MB, o null para el default
   * @param maxFiles cantidad de archivos, o null para el default
   * @param interactionLimit interacciones por período, o null para el default
   * @param interactionPeriod DAILY, WEEKLY o MONTHLY, o null para el default */
  public record Change(@JsonProperty("max_file_mb") Integer maxFileMb, @JsonProperty("max_files") Integer maxFiles,
      @JsonProperty("interaction_limit") Integer interactionLimit,
      @JsonProperty("interaction_period") String interactionPeriod) { }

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

  /** @param configured lo fijado; un campo en null usa el default
   * @param effective lo que rige para los alumnos
   * @param defaults lo que rige sin nada fijado
   * @param ceilings lo más alto que se puede fijar (el período no tiene techo)
   * @param updatedAt último cambio, o null si nunca se fijó
   * @param updatedBy quién lo fijó */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record SettingsView(@JsonUnwrapped Values configured, Values effective, Values defaults,
      Values ceilings, @JsonProperty("updated_at") OffsetDateTime updatedAt,
      @JsonProperty("updated_by") UUID updatedBy) {
    static SettingsView of(CourseSettings view) {
      var stored = view.stored();
      var ceilings = Values.of(view.ceilings());
      return new SettingsView(Values.ofStored(stored == null ? null : stored.overrides()),
          Values.of(view.effective()), Values.of(view.defaults()),
          new Values(ceilings.maxFileMb(), ceilings.maxFiles(), ceilings.interactionLimit(), null),
          stored == null ? null : stored.updatedAt(), stored == null ? null : stored.updatedBy());
    }
  }
}

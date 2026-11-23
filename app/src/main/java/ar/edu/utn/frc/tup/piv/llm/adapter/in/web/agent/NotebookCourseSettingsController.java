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
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookCourseExtras;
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
   * @param interactionPeriod cada cuánto se restablecen
   * @param maxLinksAndNotes cantidad de links, videos y notas */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record Limits(@JsonProperty("max_file_mb") Long maxFileMb, @JsonProperty("max_files") Integer maxFiles,
      @JsonProperty("interaction_limit") Integer interactionLimit,
      @JsonProperty("interaction_period") String interactionPeriod,
      @JsonProperty("max_links_and_notes") Integer maxLinksAndNotes) {
    static Limits of(NotebookCoursePolicy policy) {
      return new Limits(policy.files().maxFileMb(), policy.files().maxFiles(), policy.interactions().limit(),
          policy.interactions().period().name(), policy.files().maxLinksAndNotes());
    }
  }

  /** @param resetDay día del reinicio (semana 1..7, mes 1..31 o 0 = último)
   * @param resetHour hora del reinicio, de Córdoba
   * @param resetMinute minutos del reinicio
   * @param notebookEnabled si el cuaderno está disponible
   * @param studentKeyEnabled si el alumno puede usar su propia key
   * @param studentKeyDailyLimit tope diario de interacciones con la key propia */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record Extras(@JsonProperty("reset_day") Integer resetDay, @JsonProperty("reset_hour") Integer resetHour,
      @JsonProperty("reset_minute") Integer resetMinute, @JsonProperty("notebook_enabled") Boolean notebookEnabled,
      @JsonProperty("student_key_enabled") Boolean studentKeyEnabled,
      @JsonProperty("student_key_daily_limit") Integer studentKeyDailyLimit) {
    static Extras of(NotebookCourseSettingsService.Rules rules) {
      var reset = rules.reset();
      return new Extras(reset.day(), reset.hour(), reset.minute(), rules.notebookOn(), rules.studentKeyOn(),
          rules.studentKeyDailyLimit());
    }

    static Extras ofStored(NotebookCourseExtras stored) {
      return new Extras(stored.resetDay(), stored.resetHour(), stored.resetMinute(), stored.notebookEnabled(),
          stored.studentKeyEnabled(), stored.studentKeyDailyLimit());
    }
  }

  /** @param limits topes y límite de preguntas
   * @param extras reinicio e interruptores */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record Values(@JsonUnwrapped Limits limits, @JsonUnwrapped Extras extras) {
    static Values ofStored(NotebookCoursePolicy.Overrides stored) {
      if (stored == null) {
        return new Values(new Limits(null, null, null, null, null), Extras.ofStored(NotebookCourseExtras.NONE));
      }
      Long bytes = stored.files().maxFileBytes();
      var period = stored.interactions().period();
      return new Values(new Limits(bytes == null ? null : bytes / NotebookFileLimits.BYTES_PER_MB,
          stored.files().maxFiles(), stored.interactions().limit(), period == null ? null : period.name(),
          stored.files().maxLinksAndNotes()), Extras.ofStored(stored.extras()));
    }
  }

  /** @param maxFileMb tope por archivo en MB
   * @param maxFiles cantidad de archivos
   * @param interactionLimit techo de interacciones del período que rige
   * @param interactionLimits techo de interacciones de cada período
   * @param maxLinksAndNotes cantidad de links, videos y notas */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record CeilingsView(@JsonProperty("max_file_mb") long maxFileMb, @JsonProperty("max_files") int maxFiles,
      @JsonProperty("interaction_limit") int interactionLimit,
      @JsonProperty("interaction_limits") Map<String, Integer> interactionLimits,
      @JsonProperty("max_links_and_notes") int maxLinksAndNotes) {
    static CeilingsView of(CourseSettings view) {
      var ceilings = view.ceilings();
      return new CeilingsView(ceilings.files().maxFileMb(), ceilings.files().maxFiles(),
          ceilings.interactions().get(view.effective().policy().interactions().period()),
          byName(ceilings.interactions()), ceilings.files().maxLinksAndNotes());
    }
  }

  static Map<String, Integer> byName(Map<InteractionPeriod, Integer> values) {
    var byPeriod = new TreeMap<String, Integer>();
    values.forEach((period, limit) -> byPeriod.put(period.name(), limit));
    return byPeriod;
  }

  /** @param values lo que rige sin nada fijado: lo de la institución
   * @param interactionLimits límite por defecto de cada período */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record DefaultsView(@JsonUnwrapped Values values,
      @JsonProperty("interaction_limits") Map<String, Integer> interactionLimits) { }

  /** @param updatedAt último cambio, o null si nunca se fijó
   * @param updatedBy quién lo fijó */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record Audit(@JsonProperty("updated_at") OffsetDateTime updatedAt,
      @JsonProperty("updated_by") UUID updatedBy) { }

  /** @param answersWith INSTITUTION o TEACHER: con qué key responde el curso
   * @param editable si el docente puede cambiarlo: solo con su propia key
   * @param uploadLimitMb techo técnico de cada archivo, en MB */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record KeyMode(@JsonProperty("answers_with") String answersWith,
      @JsonProperty("editable") boolean editable, @JsonProperty("upload_limit_mb") long uploadLimitMb) {
    static KeyMode of(CourseSettings view) {
      boolean teacher = view.effective().teacherKey();
      return new KeyMode(teacher ? "TEACHER" : "INSTITUTION", teacher,
          view.uploadLimitBytes() / NotebookFileLimits.BYTES_PER_MB);
    }
  }

  /** @param configured lo fijado; un campo en null sigue a la institución
   * @param effective lo que rige para los alumnos
   * @param defaults lo de la institución
   * @param ceilings lo más alto que se puede fijar con la key de la institución
   * @param audit último cambio y quién lo hizo
   * @param key con qué key responde y si rigen los máximos */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record SettingsView(@JsonUnwrapped Values configured, Values effective, DefaultsView defaults,
      CeilingsView ceilings, @JsonUnwrapped Audit audit, @JsonUnwrapped KeyMode key) {
    static SettingsView of(CourseSettings view) {
      var stored = view.stored();
      var effective = view.effective();
      return new SettingsView(Values.ofStored(stored == null ? null : stored.overrides()),
          new Values(Limits.of(effective.policy()), Extras.of(effective.rules())),
          new DefaultsView(new Values(Limits.of(view.defaults()), Extras.of(view.institution())),
              byName(view.ceilings().interactionDefaults())),
          CeilingsView.of(view),
          new Audit(stored == null ? null : stored.updatedAt(), stored == null ? null : stored.updatedBy()),
          KeyMode.of(view));
    }
  }
}

package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;

import ar.edu.utn.frc.tup.p4.authz.RequirePermission;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.HumanPrincipalSupport;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookInstitutionSettingsService;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookInstitutionSettingsService.InstitutionSettings;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.InteractionPeriod;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookFileLimits;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookInstitutionPolicy;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** El ADMIN configura el cuaderno del alumno para toda su organización: si
 * está disponible, la key propia del alumno, preguntas y reinicio, archivos
 * y los techos de los docentes. */
@RestController
@RequestMapping("${app.api.private-path}/admin/notebook/settings")
public class NotebookInstitutionSettingsController {
  /** Lo que fija el ADMIN. */
  private final NotebookInstitutionSettingsService settings;
  /** Organización del pedido. */
  private final OrganizationScopeContext organizations;

  /** @param settingsParam lo que fija el ADMIN
   * @param organizationsParam organización del pedido */
  public NotebookInstitutionSettingsController(NotebookInstitutionSettingsService settingsParam,
      OrganizationScopeContext organizationsParam) {
    this.settings = settingsParam;
    this.organizations = organizationsParam;
  }

  /** @return lo que rige, los valores del servicio y los topes técnicos */
  @RequirePermission(value = "llm.catalog.read", legacyRoles = {ADMIN_ROLE})
  @GetMapping
  public SettingsView get() {
    HumanPrincipalSupport.requireUser();
    return SettingsView.of(settings.view(organizations.requireOrganizationId()));
  }

  /** Reemplaza todo: cada campo es obligatorio.
   * @param request lo nuevo
   * @return cómo queda */
  @RequirePermission(value = "llm.catalog.write", legacyRoles = {ADMIN_ROLE})
  @PutMapping
  public SettingsView put(@RequestBody JsonNode request) {
    UUID actor = HumanPrincipalSupport.requireUser().delegatedUserId();
    var change = NotebookInstitutionRequest.parse(request);
    return SettingsView.of(settings.update(organizations.requireOrganizationId(), change, actor));
  }

  /** @param period cada cuánto vuelven a cero
   * @param limit preguntas por período
   * @param resetDay semana 1 a 7 (lunes 1); mes 1 a 31 o 0 = último; día null
   * @param resetHour hora del reinicio
   * @param resetMinute minutos del reinicio
   * @param studentKeyDailyLimit tope diario de interacciones con la key propia */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record QuestionsView(String period, int limit, @JsonProperty("reset_day") Integer resetDay,
      @JsonProperty("reset_hour") int resetHour, @JsonProperty("reset_minute") int resetMinute,
      @JsonProperty("student_key_daily_limit") int studentKeyDailyLimit) { }

  /** @param maxFiles archivos por alumno
   * @param maxFileMb tamaño de cada archivo, en MB
   * @param maxLinksAndNotes links, videos y notas por alumno */
  public record FilesView(@JsonProperty("max_files") int maxFiles, @JsonProperty("max_file_mb") long maxFileMb,
      @JsonProperty("max_links_and_notes") int maxLinksAndNotes) {
    static FilesView of(NotebookFileLimits files) {
      return new FilesView(files.maxFiles(), files.maxFileMb(), files.maxLinksAndNotes());
    }
  }

  /** @param questions techo de preguntas de cada período: daily, weekly, monthly
   * @param files techo de archivos */
  public record TeacherLimitsView(Map<String, Integer> questions, @JsonUnwrapped FilesView files) { }

  /** @param notebookEnabled si los alumnos ven el cuaderno
   * @param studentKeyEnabled si el alumno puede usar su propia key
   * @param questions preguntas y reinicio
   * @param files archivos
   * @param teacherLimits techos de los docentes */
  public record Values(@JsonProperty("notebook_enabled") boolean notebookEnabled,
      @JsonProperty("student_key_enabled") boolean studentKeyEnabled, QuestionsView questions, FilesView files,
      @JsonProperty("teacher_limits") TeacherLimitsView teacherLimits) {
    static Values of(NotebookInstitutionPolicy policy) {
      var rule = policy.defaults().interactions();
      var reset = policy.reset();
      var ceilings = new TreeMap<String, Integer>();
      for (InteractionPeriod period : InteractionPeriod.values()) {
        ceilings.put(period.name().toLowerCase(Locale.ROOT), policy.bounds().interactionCeilings().get(period));
      }
      return new Values(policy.switches().notebookEnabled(), policy.switches().studentKeyAllowed(),
          new QuestionsView(rule.period().name(), rule.limit(), reset.day(), reset.hour(), reset.minute(),
              policy.switches().studentKeyDailyLimit()),
          FilesView.of(policy.defaults().files()),
          new TeacherLimitsView(ceilings, FilesView.of(policy.bounds().fileCeiling())));
    }
  }

  /** @param maxFileMb tamaño más alto, por el multipart
   * @param maxFiles archivos más altos
   * @param maxQuestions preguntas por período más altas
   * @param maxLinksAndNotes links y notas más altos */
  public record TechnicalView(@JsonProperty("max_file_mb") long maxFileMb, @JsonProperty("max_files") int maxFiles,
      @JsonProperty("max_questions") int maxQuestions, @JsonProperty("max_links_and_notes") int maxLinksAndNotes) { }

  /** @param values lo que rige en la organización
   * @param serviceDefaults lo que rige sin nada guardado
   * @param technical topes técnicos
   * @param customizedCourses cursos con valores propios del docente
   * @param updatedAt último cambio, o null si nunca se guardó
   * @param updatedBy quién lo guardó */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record SettingsView(@JsonUnwrapped Values values, @JsonProperty("service_defaults") Values serviceDefaults,
      TechnicalView technical, @JsonProperty("customized_courses") List<UUID> customizedCourses,
      @JsonProperty("updated_at") OffsetDateTime updatedAt, @JsonProperty("updated_by") UUID updatedBy) {
    static SettingsView of(InstitutionSettings view) {
      var technical = view.technical();
      var stored = view.stored();
      return new SettingsView(Values.of(view.current()), Values.of(view.serviceDefaults()),
          new TechnicalView(technical.maxFileBytes() / NotebookFileLimits.BYTES_PER_MB, technical.maxFiles(),
              technical.maxQuestions(), technical.maxLinksAndNotes()), view.customizedCourses(),
          stored == null ? null : stored.updatedAt(), stored == null ? null : stored.updatedBy());
    }
  }
}

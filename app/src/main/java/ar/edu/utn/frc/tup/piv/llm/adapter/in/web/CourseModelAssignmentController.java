package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseModelAssignmentService;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Max;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Modelos por función de un curso (ADR-027 §4): el docente activo del curso
 * los ve; desde el 2026-10-21 solo un ADMIN los cambia. Sin personalizar, rige
 * la configuración global. */
@RestController
public class CourseModelAssignmentController {
  /** Reglas de asignación por curso. */
  private final CourseModelAssignmentService service;

  /** ADMIN o servicio delegante. */
  private final GoldenSetAuthorization authorization;

  /** Docente activo del curso. */
  private final CourseAuthorization courses;

  /** @param serviceParam asignaciones por curso
   * @param authorizationParam autorización base
   * @param coursesParam autorización de docente del curso */
  public CourseModelAssignmentController(
      CourseModelAssignmentService serviceParam, GoldenSetAuthorization authorizationParam,
      CourseAuthorization coursesParam) {
    this.service = serviceParam;
    this.authorization = authorizationParam;
    this.courses = coursesParam;
  }

  /** "Modelos del curso": las funciones del curso con su origen.
   * @param courseId curso
   * @return lo que rige para cada función */
  @GetMapping("${app.api.private-path}/courses/{courseId}/model-assignments")
  public AssignmentPage list(@PathVariable UUID courseId) {
    courses.requireCourseManager(courseId, authorization::require);
    return new AssignmentPage(service.list(courseId).stream().map(CourseModelAssignmentController::view).toList());
  }

  /** "Personalizar para este curso".
   * @param courseId curso
   * @param function tutor, moderator, evaluator o embedding
   * @param request principal y respaldos (solo tutor)
   * @return la función como queda */
  @PutMapping("${app.api.private-path}/courses/{courseId}/model-assignments/{function}")
  public AssignmentView assign(
      @PathVariable UUID courseId, @PathVariable String function, @Valid @RequestBody AssignmentRequest request) {
    var actor = courses.requireCourseAiAdmin(courseId, authorization::require);
    if (request.backups() != null && request.backups().stream().map(Backup::priority).distinct().count()
        != request.backups().size()) {
      throw new IllegalArgumentException("Las prioridades de respaldo no pueden repetirse");
    }
    List<UUID> chain = new java.util.ArrayList<>();
    chain.add(request.principal());
    if (request.backups() != null) {
      request.backups().stream().sorted(java.util.Comparator.comparingInt(Backup::priority))
          .map(Backup::modelDeploymentId).forEach(chain::add);
    }
    return view(service.assign(courseId, parse(function), chain, actor.delegatedUserId()));
  }

  /** "Volver a la configuración global".
   * @param courseId curso
   * @param function función
   * @return la función como queda */
  @DeleteMapping("${app.api.private-path}/courses/{courseId}/model-assignments/{function}")
  public AssignmentView reset(@PathVariable UUID courseId, @PathVariable String function) {
    courses.requireCourseAiAdmin(courseId, authorization::require);
    return view(service.reset(courseId, parse(function)));
  }

  /** Indicador "N cursos lo personalizan" de Modelos LLM (solo ADMIN).
   * @return qué cursos personalizan cada función */
  @GetMapping("${app.api.private-path}/admin/course-model-overrides")
  public OverridePage overrides() {
    authorization.requireModelAdmin();
    return new OverridePage(service.overrides().stream()
        .map(o -> new OverrideView(o.function(), o.courseCohortId(), o.activationState())).toList());
  }

  static ModelFunction parse(String raw) {
    ModelFunction function;
    try {
      function = ModelFunction.valueOf(raw.toUpperCase(Locale.ROOT));
    } catch (IllegalArgumentException unknown) {
      throw new IllegalArgumentException("Función desconocida: " + raw, unknown);
    }
    if (!function.courseAssignable()) {
      throw new IllegalArgumentException("Función desconocida: " + raw);
    }
    return function;
  }

  static AssignmentView view(CourseModelAssignmentService.FunctionView view) {
    List<Backup> backups = new java.util.ArrayList<>();
    for (int i = 0; i < view.backups().size(); i++) {
      backups.add(new Backup(view.backups().get(i), i + 1));
    }
    return new AssignmentView(view.function().name(), view.source(), view.principal(), backups, view.activationState(),
        new AssignedView(view.assignedBy(), view.assignedAt()));
  }

  /** @param principal modelo principal
   * @param backups respaldos con prioridad (solo tutor) */
  public record AssignmentRequest(
      @NotNull @JsonProperty("principal_model_deployment_id") UUID principal, List<@NotNull @Valid Backup> backups) { }

  /** @param modelDeploymentId modelo de respaldo
   * @param priority 1 o 2 */
  public record Backup(@NotNull @JsonProperty("model_deployment_id") UUID modelDeploymentId,
      @Min(1) @Max(2) int priority) { }

  /** @param function función en mayúscula
   * @param source {@code COURSE} (personalizada) o {@code GLOBAL} (hereda)
   * @param principal modelo principal, o nulo si la global no tiene
   * @param backups respaldos
   * @param activationState {@code ACTIVE} o {@code PENDING_CALIBRATION}
   * @param assigned quién la asignó y cuándo (en el JSON, al mismo nivel) */
  public record AssignmentView(
      String function, String source, @JsonProperty("principal_model_deployment_id") UUID principal,
      List<Backup> backups, @JsonProperty("activation_state") String activationState,
      @com.fasterxml.jackson.annotation.JsonUnwrapped AssignedView assigned) { }

  /** Gana la última asignación; nulos si la función usa la configuración global.
   * @param assignedBy quién la asignó en el curso
   * @param assignedAt cuándo */
  public record AssignedView(
      @JsonProperty("assigned_by_user_id") UUID assignedBy,
      @JsonProperty("assigned_at") java.time.Instant assignedAt) { }

  /** @param items las funciones del curso */
  public record AssignmentPage(List<AssignmentView> items) { }

  /** @param function función en mayúscula
   * @param courseCohortId curso que la personaliza
   * @param activationState estado de activación */
  public record OverrideView(
      String function, @JsonProperty("course_cohort_id") UUID courseCohortId,
      @JsonProperty("activation_state") String activationState) { }

  /** @param items personalizaciones */
  public record OverridePage(List<OverrideView> items) { }
}

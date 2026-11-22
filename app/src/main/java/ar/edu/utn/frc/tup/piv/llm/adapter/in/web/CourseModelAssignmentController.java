package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_READ_ONLY_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseModelAssignmentService;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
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
  /** Scope con el que Back Office llega a estas rutas como servicio. */
  private static final String SERVICE_SCOPE = "llm.golden-set.manage";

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
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.provider-credential.read",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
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
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.course-ai.write",
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PutMapping("${app.api.private-path}/courses/{courseId}/model-assignments/{function}")
  public AssignmentView assign(
      @PathVariable UUID courseId, @PathVariable String function, @Valid @RequestBody AssignmentRequest request) {
    var actor = courses.requireCourseAiAdmin(courseId, authorization::require);
    if (request.backups() != null && request.backups().stream().map(Backup::priority).distinct().count()
        != request.backups().size()) {
      throw CatalogCodes.unprocessable(
          "Las prioridades de respaldo no pueden repetirse",
          "backups", CatalogCodes.VALIDATION_DUPLICATE, Map.of());
    }
    List<UUID> chain = new java.util.ArrayList<>();
    chain.add(request.principal());
    if (request.backups() != null) {
      request.backups().stream().sorted(java.util.Comparator.comparingInt(Backup::priority))
          .map(Backup::modelDeploymentId).forEach(chain::add);
    }
    var result = service.assignChecked(courseId, parse(function), chain, actor.delegatedUserId());
    return view(result.view(), result.warning());
  }

  /** "Volver a la configuración global".
   * @param courseId curso
   * @param function función
   * @return la función como queda */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.course-ai.write",
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @DeleteMapping("${app.api.private-path}/courses/{courseId}/model-assignments/{function}")
  public AssignmentView reset(@PathVariable UUID courseId, @PathVariable String function) {
    courses.requireCourseAiAdmin(courseId, authorization::require);
    return view(service.reset(courseId, parse(function)));
  }

  /** Indicador "N cursos lo personalizan" de Modelos LLM (solo ADMIN).
   * @return qué cursos personalizan cada función */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.course-ai.read",
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @GetMapping("${app.api.private-path}/admin/course-model-overrides")
  public OverridePage overrides() {
    authorization.requirePermittedModelAdmin();
    return new OverridePage(service.overrides().stream()
        .map(o -> new OverrideView(o.function(), o.courseCohortId(), o.activationState())).toList());
  }

  static ModelFunction parse(String raw) {
    return parse(raw, "function");
  }

  /** @param raw nombre de la función recibido
   * @param field campo del pedido que lo trajo, para el error de validación
   * @return la función asignable */
  static ModelFunction parse(String raw, String field) {
    ModelFunction function;
    try {
      function = ModelFunction.valueOf(raw.toUpperCase(Locale.ROOT));
    } catch (IllegalArgumentException unknown) {
      throw unknownFunction(raw, field, unknown);
    }
    if (!function.courseAssignable()) {
      throw unknownFunction(raw, field, null);
    }
    return function;
  }

  /** @param raw nombre de la función recibido
   * @param field campo del pedido que lo trajo
   * @param cause causa original, o {@code null}
   * @return validación 422 con las funciones permitidas */
  static CodedException unknownFunction(String raw, String field, Throwable cause) {
    List<String> allowed = Arrays.stream(ModelFunction.values()).filter(ModelFunction::assignable)
        .map(Enum::name).toList();
    return CatalogCodes.unprocessable("Función desconocida: " + raw, field,
        CatalogCodes.VALIDATION_INVALID_VALUE, Map.of("allowed", allowed), cause);
  }

  static AssignmentView view(CourseModelAssignmentService.FunctionView view) {
    return view(view, null);
  }

  static AssignmentView view(CourseModelAssignmentService.FunctionView view,
      ar.edu.utn.frc.tup.piv.llm.application.model.AssignmentWarning warning) {
    List<Backup> backups = new java.util.ArrayList<>();
    for (int i = 0; i < view.backups().size(); i++) {
      backups.add(new Backup(view.backups().get(i), i + 1));
    }
    return new AssignmentView(view.function().name(), view.source(), view.principal(), backups, view.activationState(),
        view.inheritedFrom(), new AssignedView(view.assignedBy(), view.assignedAt()),
        ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.AssignmentWarningView.of(warning));
  }

  /** @param principal modelo principal
   * @param backups respaldos con prioridad (solo tutor) */
  public record AssignmentRequest(
      @NotNull @JsonProperty("principal_model_deployment_id") UUID principal, List<@NotNull @Valid Backup> backups) { }

  /** @param modelDeploymentId modelo de respaldo
   * @param priority 1 o 2 */
  public record Backup(@NotNull @JsonProperty("model_deployment_id") UUID modelDeploymentId,
      @Min(1) @Max(2) int priority) { }

  // function: función en mayúscula. source: COURSE (personalizada) o GLOBAL
  // (hereda). principal: modelo principal, o nulo si la global no tiene.
  // backups: respaldos. activationState: ACTIVE o PENDING_CALIBRATION.
  // inheritedFrom: siempre nulo desde la 4.95.0 (se conserva en el contrato).
  // assigned: quién la asignó y cuándo (en el JSON, al mismo nivel).
  public record AssignmentView(
      String function, String source, @JsonProperty("principal_model_deployment_id") UUID principal,
      List<Backup> backups, @JsonProperty("activation_state") String activationState,
      @JsonProperty("inherited_from") String inheritedFrom,
      @com.fasterxml.jackson.annotation.JsonUnwrapped AssignedView assigned,
      @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
      ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.AssignmentWarningView warning) { }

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

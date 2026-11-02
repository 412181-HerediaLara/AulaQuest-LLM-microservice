package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_READ_ONLY_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.PublishPresetRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.preset.ClonedRubricResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.preset.PresetDetailResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.preset.PresetPageResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationPresetService;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.PresetVisibility;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Catálogo comunitario de plantillas de evaluación. Convive con el
 * catálogo institucional de {@code /api/llm/rubric-templates}. */
@RestController
@RequestMapping("/api/llm/evaluation-presets")
public class EvaluationPresetController {
  /** Casos de uso de la biblioteca de plantillas. */
  private final EvaluationPresetService service;
  /** Identidad del llamador autenticado por el gateway. */
  private final GoldenSetAuthorization authorization;
  /** Exige docente activo del curso destino al clonar. */
  private final CourseAuthorization courseAuthorization;

  /** @param serviceParam casos de uso de plantillas.
   * @param authorizationParam resolución de identidad del llamador.
   * @param courseAuthorizationParam autorización de docente del curso. */
  public EvaluationPresetController(
      EvaluationPresetService serviceParam,
      GoldenSetAuthorization authorizationParam,
      CourseAuthorization courseAuthorizationParam) {
    this.service = serviceParam;
    this.authorization = authorizationParam;
    this.courseAuthorization = courseAuthorizationParam;
  }

  /** @param q texto a buscar en título o descripción, opcional.
   * @param courseId curso opcional para incluir presets COURSE.
   * @param page número de página (desde 0).
   * @param size tamaño de página.
   * @return plantillas públicas y privadas propias. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.rubric.read",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @GetMapping
  public PresetPageResponse list(
      @RequestParam(required = false) String q,
      @RequestParam(name = "course_id", required = false) UUID courseId,
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "20") int size) {
    return PresetPageResponse.from(service.findAvailable(authorization.requirePermittedUser(), courseId, q, page, size));
  }

  /** @param id plantilla buscada.
   * @param courseId curso opcional para leer un preset COURSE.
   * @return la plantilla completa si es visible para el llamador. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.rubric.read",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @GetMapping("/{id}")
  public PresetDetailResponse get(
      @PathVariable UUID id, @RequestParam(name = "course_id", required = false) UUID courseId) {
    return PresetDetailResponse.from(service.findById(id, courseId, authorization.requirePermittedUser()));
  }

  /** Una plantilla COURSE escribe en el curso destino: exige escritura, no solo
   * docencia. Las visibilidades sin curso (PUBLIC, PRIVATE) siguen solo con
   * docencia humana.
   * @param request datos de la plantilla.
   * @param idempotencyKey clave de idempotencia.
   * @return 201 con la plantilla creada. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.rubric.write",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PostMapping
  public ResponseEntity<PresetDetailResponse> publish(
      @Valid @RequestBody PublishPresetRequest request,
      @RequestHeader("Idempotency-Key") UUID idempotencyKey) {
    CallerIdentity actor = authorization.requirePermittedUser();
    if (request.visibility() == PresetVisibility.COURSE && request.courseId() != null) {
      courseAuthorization.requireCourseMutation(request.courseId(), actor);
    }
    PresetDetailResponse created =
        PresetDetailResponse.from(
            service.publish(
                new EvaluationPresetService.PublishPresetCommand(
                    request.title(),
                    request.description(),
                    request.authorName(),
                    request.visibility(),
                    request.courseId(),
                    new EvaluationPresetService.PresetSources(
                        request.sourceRubricVersionId(), request.sourceGoldenSetVersionId())),
                actor,
                idempotencyKey));
    return ResponseEntity.created(URI.create("/api/llm/evaluation-presets/" + created.id())).body(created);
  }

  /** @param id plantilla a clonar.
   * @param courseId curso destino; el llamador debe ser docente activo.
   * @param idempotencyKey clave de idempotencia.
   * @return 201 con el borrador de rúbrica creado en el curso. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.rubric.write",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PostMapping("/{id}/clone-to-course/{courseId}")
  public ResponseEntity<ClonedRubricResponse> cloneToCourse(
      @PathVariable UUID id,
      @PathVariable UUID courseId,
      @RequestHeader("Idempotency-Key") UUID idempotencyKey) {
    CallerIdentity actor = authorization.requirePermittedUser();
    courseAuthorization.requireCourseMutation(courseId, actor);
    ClonedRubricResponse created =
        ClonedRubricResponse.from(service.clonePresetToCourse(id, courseId, actor, idempotencyKey));
    return ResponseEntity.created(URI.create("/api/llm/courses/" + courseId + "/rubrics/" + created.id()))
        .body(created);
  }
}

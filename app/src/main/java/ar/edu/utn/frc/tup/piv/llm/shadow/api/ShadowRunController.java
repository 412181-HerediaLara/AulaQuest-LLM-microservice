package ar.edu.utn.frc.tup.piv.llm.shadow.api;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_READ_ONLY_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.shadow.api.dto.ShadowRunResponse;
import ar.edu.utn.frc.tup.piv.llm.shadow.application.ShadowRunService;
import ar.edu.utn.frc.tup.piv.llm.shadow.domain.ShadowRun;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** E-31: pedir y consultar el shadow del evaluador de un curso. Solo docentes
 * del curso. El resultado es informativo: nada de acá activa una rúbrica ni
 * emite un score. */
@RestController
@RequestMapping("${app.api.private-path}/courses/{courseId}/shadow-runs")
public class ShadowRunController {
  /** Casos de uso de pedir/consultar corridas de shadow. */
  private final ShadowRunService service;
  /** Resuelve la identidad autenticada a partir de los headers del Gateway. */
  private final GoldenSetAuthorization authorization;
  /** Verifica que el actor sea docente del curso. */
  private final CourseAuthorization courses;

  /** @param serviceParam casos de uso de pedir/consultar corridas de shadow
   * @param authorizationParam resolución de identidad desde los headers
   * @param coursesParam verificación de rol docente sobre el curso */
  public ShadowRunController(
      ShadowRunService serviceParam, GoldenSetAuthorization authorizationParam, CourseAuthorization coursesParam) {
    this.service = serviceParam;
    this.authorization = authorizationParam;
    this.courses = coursesParam;
  }

  /** Lista las corridas de shadow del curso. Requiere ser docente del curso. No
   * hay puntos de extensión pensados para subclases.
   * @param courseId curso cuyas corridas se listan
   * @return las corridas de shadow del curso */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.calibrations.read",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @GetMapping
  public Page list(@PathVariable UUID courseId) {
    auth(courseId);
    return new Page(service.list(courseId).stream().map(ShadowRunResponse::from).toList());
  }

  /** Encola una corrida de shadow para el curso. Requiere ser docente.
   * @param courseId curso sobre el que se corre el shadow
   * @param request datos del pedido de corrida
   * @param key clave de idempotencia del pedido
   * @return 202 Accepted con la corrida encolada (o la existente */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.calibration.write",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PostMapping
  public ResponseEntity<ShadowRunResponse> create(
      @PathVariable UUID courseId,
      @RequestBody Request request,
      @RequestHeader("Idempotency-Key") UUID key) {
    var actor = authMutation(courseId);
    return ResponseEntity.accepted()
        .body(
            ShadowRunResponse.from(
                service.enqueue(
                    courseId,
                    new ShadowRunService.Command(
                        request.candidateRubricVersionId(),
                        request.source(),
                        request.goldenSetVersionId(),
                        request.sampleSize(),
                        request.divergenceThreshold()),
                    key,
                    actor)));
  }

  /** Consulta una corrida de shadow del curso. Requiere ser docente del curso.
   * No hay puntos de extensión pensados para subclases.
   * @param courseId curso al que debe pertenecer la corrida
   * @param runId identificador de la corrida
   * @return la corrida */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.calibrations.read",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @GetMapping("/{runId}")
  public ShadowRunResponse get(
      @PathVariable UUID courseId, @PathVariable UUID runId) {
    auth(courseId);
    return ShadowRunResponse.from(service.get(courseId, runId));
  }

  private CallerIdentity auth(UUID courseId) {
    var actor = authorization.requirePermittedUser();
    courses.requireCourseTeacher(courseId, actor);
    return actor;
  }

  private CallerIdentity authMutation(UUID courseId) {
    var actor = authorization.requirePermittedUser();
    courses.requireCourseMutation(courseId, actor);
    return actor;
  }

  public record Request(
      @JsonProperty("candidate_rubric_version_id") UUID candidateRubricVersionId,
      ShadowRun.Source source,
      @JsonProperty("golden_set_version_id") UUID goldenSetVersionId,
      @JsonProperty("sample_size") Integer sampleSize,
      @JsonProperty("divergence_threshold") Double divergenceThreshold) { }

  public record Page(List<ShadowRunResponse> items) { }
}

package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_READ_ONLY_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.HumanPrincipalSupport;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseEvaluatorNoticePort.Notice;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseEvaluatorNoticeService;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.time.Instant;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Aviso único al curso cuando el admin cambió el evaluador global y el curso
 * quedó con el que venía usando. */
@RestController
@RequestMapping("${app.api.private-path}/courses/{courseId}/evaluator-change-notice")
public class CourseEvaluatorNoticeController {
  /** Avisos de cambio de evaluador. */
  private final CourseEvaluatorNoticeService notices;
  /** Docente del curso. */
  private final CourseAuthorization courses;

  /** @param noticesParam avisos de cambio de evaluador
   * @param coursesParam docente del curso */
  public CourseEvaluatorNoticeController(
      CourseEvaluatorNoticeService noticesParam, CourseAuthorization coursesParam) {
    this.notices = noticesParam;
    this.courses = coursesParam;
  }

  /** @param courseId curso
   * @return 200 con el aviso sin responder, o 204 si no tiene */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.calibrations.read",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @GetMapping
  public ResponseEntity<NoticeResponse> pending(@PathVariable UUID courseId) {
    // Solo personas: un servicio no tiene un curso que avisar.
    CallerIdentity human = HumanPrincipalSupport.requireUser();
    courses.requireCourseManager(courseId, () -> human);
    return notices.pending(courseId).map(NoticeResponse::from).map(ResponseEntity::ok)
        .orElseGet(() -> ResponseEntity.noContent().build());
  }

  /** @param courseId curso
   * @param request KEEP (se queda con el que tiene) o SWITCH (pasa al nuevo)
   * @return el aviso respondido; 404 sin aviso, 409 si el nuevo ya no sirve */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.calibration.write",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PostMapping("/decision")
  public NoticeResponse decide(@PathVariable UUID courseId, @RequestBody DecisionRequest request) {
    // El de solo lectura pasa la ruta; lo frena la escritura en el curso.
    CallerIdentity human = HumanPrincipalSupport.requireUser();
    var actor = courses.requireCourseEditor(courseId, () -> human);
    return NoticeResponse.from(notices.decide(courseId, request.decision(), actor));
  }

  /** @param decision KEEP o SWITCH */
  public record DecisionRequest(String decision) { }

  /** @param keptDeploymentId modelo que quedó el curso
   * @param keptModel su nombre en el proveedor
   * @param offeredDeploymentId evaluador global nuevo
   * @param offeredModel su nombre en el proveedor
   * @param createdAt cuándo cambió el global
   * @param certification equipo certificado y opción de cambio (4.120.0) */
  public record NoticeResponse(
      @JsonProperty("kept_deployment_id") UUID keptDeploymentId,
      @JsonProperty("kept_model") String keptModel,
      @JsonProperty("offered_deployment_id") UUID offeredDeploymentId,
      @JsonProperty("offered_model") String offeredModel,
      @JsonProperty("created_at") Instant createdAt,
      @JsonUnwrapped Certification certification) {

    /** Campos aditivos de 4.120.0, aplanados en la raíz del JSON.
     * @param certifiedTeam el curso se corrige con equipo certificado
     * @param switchAllowed falso con equipo certificado */
    public record Certification(
        @JsonProperty("certified_team") boolean certifiedTeam,
        @JsonProperty("switch_allowed") boolean switchAllowed) {
    }

    static NoticeResponse from(Notice notice) {
      return new NoticeResponse(notice.kept().id(), notice.kept().modelId(), notice.offered().id(),
          notice.offered().modelId(), notice.createdAt(),
          new Certification(notice.certifiedTeam(), notice.switchAllowed()));
    }
  }
}

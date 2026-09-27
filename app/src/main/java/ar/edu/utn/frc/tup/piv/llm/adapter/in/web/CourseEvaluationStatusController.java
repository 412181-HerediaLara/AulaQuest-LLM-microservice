package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseEvaluationStatusService;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.ActiveCalibration;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.ChallengeAssignment;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.PendingEvaluation;
import java.util.List;
import java.util.UUID;
import org.springframework.util.MultiValueMap;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Status for AI-usage evaluations only; this controller never exposes academic
 * grading. */
@RestController
@RequestMapping("${app.api.private-path}/courses/{courseId}")
public class CourseEvaluationStatusController {
  /** Consulta calibración activa, asignaciones y evaluaciones pendientes del
   * curso. */
  private final CourseEvaluationStatusService status;

  /** Resuelve la identidad del llamador a partir de las cabeceras. */
  private final GoldenSetAuthorization identity;

  /** Verifica que el llamador sea docente del curso. */
  private final CourseAuthorization courses;

  /** @param statusParam servicio de estado de evaluación del curso.
   * @param identityParam resolución de identidad del llamador.
   * @param coursesParam autorización de rol docente sobre el curso. */
  public CourseEvaluationStatusController(
      CourseEvaluationStatusService statusParam,
      GoldenSetAuthorization identityParam,
      CourseAuthorization coursesParam) {
    this.status = statusParam;
    this.identity = identityParam;
    this.courses = coursesParam;
  }

  /** Consulta la calibración actualmente activa del curso.
   * @param courseId curso a consultar.
   * @param headers cabeceras HTTP con la identidad del llamador.
   * @return 200 con la calibración activa, o 404 si el curso no tiene */
  @GetMapping("/active-calibration")
  public ResponseEntity<ActiveCalibration> activeCalibration(
      @PathVariable UUID courseId, @RequestHeader MultiValueMap<String, String> headers) {
    authorize(courseId, headers);
    return status
        .activeCalibration(courseId)
        .map(ResponseEntity::ok)
        .orElseGet(() -> ResponseEntity.notFound().build());
  }

  /** Lista las asignaciones de calibración por desafío del curso.
   * @param courseId curso a consultar.
   * @param headers cabeceras HTTP con la identidad del llamador.
   * @return página con las asignaciones del curso. */
  @GetMapping("/challenge-calibration-assignments")
  public AssignmentPage assignments(
      @PathVariable UUID courseId, @RequestHeader MultiValueMap<String, String> headers) {
    authorize(courseId, headers);
    return new AssignmentPage(status.assignments(courseId));
  }

  /** Lista las evaluaciones pendientes del curso.
   * @param courseId curso a consultar.
   * @param headers cabeceras HTTP con la identidad del llamador.
   * @return página con las evaluaciones pendientes. */
  @GetMapping("/pending-evaluations")
  public PendingEvaluationPage pendingEvaluations(
      @PathVariable UUID courseId, @RequestHeader MultiValueMap<String, String> headers) {
    authorize(courseId, headers);
    return new PendingEvaluationPage(status.pendingEvaluations(courseId));
  }

  private void authorize(UUID courseId, MultiValueMap<String, String> headers) {
    var actor = identity.require(headers);
    courses.requireTeacher(courseId, actor, headers);
  }

  public record AssignmentPage(List<ChallengeAssignment> items) { }

  public record PendingEvaluationPage(List<PendingEvaluation> items) { }
}

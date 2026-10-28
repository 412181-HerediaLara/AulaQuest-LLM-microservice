package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_READ_ONLY_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.calibration.CalibrationRunResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import org.springframework.beans.factory.annotation.Autowired;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.ChallengeSubcalibrationService;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

// Calibración propia de un desafío (D-07 a D-09). Sin ella, el desafío hereda
// la calibración activa del curso.
/** Corre, activa o deja la calibración propia de un desafío. */
@RestController
@RequestMapping("${app.api.private-path}/courses/{courseCohorteId}/challenge-calibrations/{challengeId}")
public class ChallengeSubcalibrationController {
  /** Calibración propia del desafío. */
  private final ChallengeSubcalibrationService subcalibrations;
  /** Identidad del llamador. */
  private final GoldenSetAuthorization identity;
  /** Docente activo del curso. */
  private final CourseAuthorization courses;
  /** Guarda de disponibilidad de IA por cohorte (#prob-curso-sin-ia-sin-llm). */
  private final CourseAiGuard courseAiGuard;

  /** @param subcalibrationsParam calibración propia del desafío
   * @param identityParam identidad del llamador
   * @param coursesParam docente activo del curso
   * @param courseAiGuardParam guarda de disponibilidad de IA por cohorte */
  @Autowired
  public ChallengeSubcalibrationController(ChallengeSubcalibrationService subcalibrationsParam,
      GoldenSetAuthorization identityParam, CourseAuthorization coursesParam,
      CourseAiGuard courseAiGuardParam) {
    this.subcalibrations = subcalibrationsParam;
    this.identity = identityParam;
    this.courses = coursesParam;
    this.courseAiGuard = courseAiGuardParam;
  }

  /** @param subcalibrationsParam calibración propia del desafío
   * @param identityParam identidad del llamador
   * @param coursesParam docente activo del curso */
  public ChallengeSubcalibrationController(ChallengeSubcalibrationService subcalibrationsParam,
      GoldenSetAuthorization identityParam, CourseAuthorization coursesParam) {
    this(subcalibrationsParam, identityParam, coursesParam, null);
  }

  /** @param courseCohorteId curso
   * @param challengeId desafío
   * @param idempotencyKey clave del pedido
   * @return la corrida encolada, con el mismo evaluador que calibra el curso */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.calibration.write",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PostMapping("/runs")
  public ResponseEntity<CalibrationRunResponse> run(@PathVariable UUID courseCohorteId,
      @PathVariable UUID challengeId, @RequestHeader("Idempotency-Key") UUID idempotencyKey) {
    CallerIdentity actor = mutation(courseCohorteId);
    if (courseAiGuard != null) {
      courseAiGuard.requireCalibration(courseCohorteId, AiCallDomain.PLATFORM);
    }
    var run = subcalibrations.start(new ChallengeSubcalibrationService.Start(
        courseCohorteId, challengeId, idempotencyKey, actor));
    return ResponseEntity.accepted().body(CalibrationRunController.toRunResponse(run));
  }

  /** @param courseCohorteId curso
   * @param challengeId desafío
   * @param request corrida propia aprobada que pasa a regir
   * @return qué calibración rige ahora */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.calibration.write",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PostMapping("/activation")
  public GoverningResponse activate(@PathVariable UUID courseCohorteId, @PathVariable UUID challengeId,
      @Valid @RequestBody ActivationRequest request) {
    subcalibrations.activate(courseCohorteId, challengeId, request.runId(), mutation(courseCohorteId));
    return governing(courseCohorteId, challengeId);
  }

  /** @param courseCohorteId curso
   * @param challengeId desafío
   * @return qué calibración rige ahora: la del curso */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.calibration.write",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @DeleteMapping("/activation")
  public GoverningResponse inherit(@PathVariable UUID courseCohorteId, @PathVariable UUID challengeId) {
    subcalibrations.inherit(courseCohorteId, challengeId, mutation(courseCohorteId));
    return governing(courseCohorteId, challengeId);
  }

  /** @param courseCohorteId curso
   * @param challengeId desafío
   * @return qué calibración rige al desafío y si es propia o heredada */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.calibrations.read",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @GetMapping("/governing")
  public GoverningResponse governing(@PathVariable UUID courseCohorteId, @PathVariable UUID challengeId) {
    CallerIdentity actor = identity.requirePermittedUser();
    courses.requireCourseTeacher(courseCohorteId, actor);
    var current = subcalibrations.governing(courseCohorteId, challengeId);
    return new GoverningResponse(current.source().name(), current.runId());
  }

  private CallerIdentity mutation(UUID courseId) {
    CallerIdentity actor = identity.requirePermittedUser();
    courses.requireCourseMutation(courseId, actor);
    return actor;
  }

  /** @param runId corrida propia aprobada */
  public record ActivationRequest(@NotNull @JsonProperty("run_id") UUID runId) { }

  /** @param source {@code CHALLENGE} (propia), {@code COURSE} (heredada)
   *     o {@code NONE}
   * @param runId corrida que rige, o {@code null} */
  public record GoverningResponse(String source, @JsonProperty("calibration_run_id") UUID runId) { }
}

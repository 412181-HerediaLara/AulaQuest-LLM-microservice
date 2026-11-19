package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_READ_ONLY_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.CalibrationMetricsResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.calibration.ActiveCalibrationResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationActivationPreviewService;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationActivationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationMigrationConfirmation;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseEvaluationStatusService;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Explicit two-step activation prevents unreviewed migration of course
 * challenges. */
@RestController
@RequestMapping("${app.api.private-path}/courses/{courseId}/calibrations/{runId}")
public class CalibrationActivationController {
  /** Scope de servicio que acepta el contrato de estas rutas. */
  private static final String SERVICE_SCOPE = "llm.golden-set.manage";

  /** Calcula qué desafíos son migrables/bloqueados antes de activar. */
  private final CalibrationActivationPreviewService previews;

  /** Emite y valida el token de confirmación de la vista previa. */
  private final CalibrationMigrationConfirmation confirmations;

  /** Activa la calibración y migra los desafíos elegidos. */
  private final CalibrationActivationService activation;

  /** Consulta la calibración activa de un curso tras la activación. */
  private final CourseEvaluationStatusService status;

  /** Resuelve la identidad del llamador a partir de las cabeceras. */
  private final GoldenSetAuthorization identity;

  /** Verifica que el llamador sea docente del curso. */
  private final CourseAuthorization courses;

  /** @param previewsParam servicio de vista previa de activación.
   * @param confirmationsParam emisor/validador del token de confirmación.
   * @param activationParam servicio que activa y migra la calibración.
   * @param statusParam consulta de estado de evaluación del curso.
   * @param identityParam resolución de identidad del llamador.
   * @param coursesParam autorización de rol docente sobre el curso. */
  public CalibrationActivationController(
      CalibrationActivationPreviewService previewsParam,
      CalibrationMigrationConfirmation confirmationsParam,
      CalibrationActivationService activationParam,
      CourseEvaluationStatusService statusParam,
      GoldenSetAuthorization identityParam,
      CourseAuthorization coursesParam) {
    this.previews = previewsParam;
    this.confirmations = confirmationsParam;
    this.activation = activationParam;
    this.status = statusParam;
    this.identity = identityParam;
    this.courses = coursesParam;
  }

  /** Calcula qué desafíos son migrables a la calibración y emite un token.
   * @param courseId curso propietario de la calibración.
   * @param runId calibración a activar.
   * @return preview con el token y los desafíos migrables/bloqueados. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.calibration.write",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PostMapping("/activate-preview")
  public ActivationPreview preview(
      @PathVariable UUID courseId, @PathVariable UUID runId) {
    authorizeMutation(courseId);
    var preview = previews.preview(courseId, runId);
    String token = confirmations.issue(courseId, runId, Set.copyOf(preview.migrable()));
    // El equipo incompleto se muestra al activar, sin bloquearla.
    var team = previews.team(runId).map(CalibrationMetricsResponse.TeamRun::of).orElse(null);
    // Un paquete sin efecto, o que aleja al evaluador, se avisa sin bloquear.
    var effect = previews.effect(runId).map(CalibrationMetricsResponse.EffectRun::of).orElse(null);
    return new ActivationPreview(token, preview.migrable(), preview.locked(), team, effect);
  }

  /** Activa la calibración vigente, migra lo confirmado en {@link #preview}.
   * @param courseId curso propietario de la calibración.
   * @param runId calibración a activar.
   * @param input token de confirmación y desafíos a migrar.
   * @return la calibración activa resultante. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.calibration.write",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PostMapping("/activate")
  public ResponseEntity<ActiveCalibrationResponse> activate(
      @PathVariable UUID courseId,
      @PathVariable UUID runId,
      @RequestBody ActivationInput input) {
    CallerIdentity actor = authorizeMutation(courseId);
    activation.activateAndMigrate(
        courseId, runId, actor, input.previewToken(), input.challengeIds());
    return status
        .activeCalibration(courseId)
        .map(ActiveCalibrationResponse::from)
        .map(ResponseEntity::ok)
        .orElseThrow(
            () -> new IllegalStateException("No se pudo recuperar la calibración activada"));
  }

  private CallerIdentity authorizeMutation(UUID courseId) {
    var actor = identity.requirePermittedUserOrService();
    courses.requireCourseMutation(courseId, actor);
    return actor;
  }

  /** @param previewToken token de confirmación emitido por la vista previa.
   * @param migrableChallengeIds desafíos elegibles para migrar.
   * @param lockedChallengeIds desafíos bloqueados por la calibración.
   * @param team equipo que certificó la calibración; ausente si no usó equipo.
   * @param effect efecto del paquete docente (con y sin); ausente si no se midió. */
  public record ActivationPreview(
      @JsonProperty("preview_token") String previewToken,
      @JsonProperty("migrable_challenge_ids") List<UUID> migrableChallengeIds,
      @JsonProperty("locked_challenge_ids") List<UUID> lockedChallengeIds,
      @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
      CalibrationMetricsResponse.TeamRun team,
      @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
      CalibrationMetricsResponse.EffectRun effect) {
    /** Vista previa con el equipo de la calibración y sin efecto medido.
     * @param previewTokenParam token de confirmación
     * @param migrableParam desafíos migrables
     * @param lockedParam desafíos bloqueados
     * @param teamParam equipo que certificó la calibración, o nulo */
    public ActivationPreview(String previewTokenParam, List<UUID> migrableParam, List<UUID> lockedParam,
        CalibrationMetricsResponse.TeamRun teamParam) {
      this(previewTokenParam, migrableParam, lockedParam, teamParam, null);
    }

    /** Vista previa sin el equipo de la calibración.
     * @param previewTokenParam token de confirmación
     * @param migrableParam desafíos migrables
     * @param lockedParam desafíos bloqueados */
    public ActivationPreview(String previewTokenParam, List<UUID> migrableParam, List<UUID> lockedParam) {
      this(previewTokenParam, migrableParam, lockedParam, null);
    }
  }

  /** @param previewToken token de confirmación de la vista previa.
   * @param challengeIds desafíos elegidos para migrar. */
  public record ActivationInput(
      @JsonProperty("preview_token") String previewToken,
      @JsonProperty("challenge_ids") Set<UUID> challengeIds) { }
}

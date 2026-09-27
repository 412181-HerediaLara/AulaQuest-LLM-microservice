package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationActivationPreviewService;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationActivationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationMigrationConfirmation;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseEvaluationStatusService;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.ActiveCalibration;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.util.MultiValueMap;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Explicit two-step activation prevents unreviewed migration of course
 * challenges. */
@RestController
@RequestMapping("${app.api.private-path}/courses/{courseId}/calibrations/{runId}")
public class CalibrationActivationController {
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
   * @param headers cabeceras HTTP con la identidad del llamador.
   * @return preview con el token y los desafíos migrables/bloqueados. */
  @PostMapping("/activate-preview")
  public ActivationPreview preview(
      @PathVariable UUID courseId, @PathVariable UUID runId, @RequestHeader MultiValueMap<String, String> headers) {
    authorize(courseId, headers);
    var preview = previews.preview(courseId, runId);
    String token = confirmations.issue(courseId, runId, Set.copyOf(preview.migrable()));
    return new ActivationPreview(token, preview.migrable(), preview.locked());
  }

  /** Activa la calibración vigente, migra lo confirmado en {@link #preview}.
   * @param courseId curso propietario de la calibración.
   * @param runId calibración a activar.
   * @param input token de confirmación y desafíos a migrar.
   * @param headers cabeceras HTTP con la identidad del llamador.
   * @return la calibración activa resultante. */
  @PostMapping("/activate")
  public ResponseEntity<ActiveCalibration> activate(
      @PathVariable UUID courseId,
      @PathVariable UUID runId,
      @RequestBody ActivationInput input,
      @RequestHeader MultiValueMap<String, String> headers) {
    CallerIdentity actor = authorize(courseId, headers);
    activation.activateAndMigrate(
        courseId, runId, actor, input.previewToken(), input.challengeIds());
    return status
        .activeCalibration(courseId)
        .map(ResponseEntity::ok)
        .orElseThrow(
            () -> new IllegalStateException("No se pudo recuperar la calibración activada"));
  }

  private CallerIdentity authorize(UUID courseId, MultiValueMap<String, String> headers) {
    var actor = identity.require(headers);
    courses.requireTeacher(courseId, actor, headers);
    return actor;
  }

  public record ActivationPreview(
      String previewToken, List<UUID> migrableChallengeIds, List<UUID> lockedChallengeIds) { }

  public record ActivationInput(String previewToken, Set<UUID> challengeIds) { }
}

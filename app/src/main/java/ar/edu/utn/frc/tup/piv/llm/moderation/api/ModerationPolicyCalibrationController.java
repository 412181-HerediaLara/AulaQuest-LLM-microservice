package ar.edu.utn.frc.tup.piv.llm.moderation.api;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import ar.edu.utn.frc.tup.piv.llm.moderation.api.dto.ModerationPolicyCalibrationResponse;
import ar.edu.utn.frc.tup.piv.llm.moderation.api.dto.ModerationPolicyCompletionRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.api.dto.ModerationPolicyPreviewResponse;
import ar.edu.utn.frc.tup.piv.llm.moderation.api.dto.ModerationPolicyResponsesResponse;
import ar.edu.utn.frc.tup.piv.llm.moderation.api.mapper.ModerationPolicyCalibrationApiMapper;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.ModerationPolicyCalibrationService;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.ModerationPolicyPreviewService;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.ModerationResponseCompletionService;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.CompletionScope;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** API admin para calibrar y examinar la política de moderación (MOD-H10b):
 * ver y completar las respuestas guardadas de los proveedores, calibrar con
 * ellas y previsualizar una versión. Mismo acceso que el corpus: ADMIN del
 * Back Office con el scope {@code llm.moderation-corpus.manage}. Ninguna
 * operación acepta texto libre. */
@RestController
public class ModerationPolicyCalibrationController {
  /** Scope de servicio que acepta el contrato de estas rutas. */
  private static final String SERVICE_SCOPE = "llm.moderation-corpus.manage";


  /** Ruta base bajo el prefijo del Gateway (H01-06). */
  private static final String BASE =
      "${app.api.private-path:/api/llm}/admin/moderation/policy";

  /** Exige ADMIN y el scope del corpus. */
  private final ModerationCorpusAuthorization authorization;
  /** Estado y completado de las respuestas guardadas. */
  private final ModerationResponseCompletionService completion;
  /** Calibración con lo guardado. */
  private final ModerationPolicyCalibrationService calibration;
  /** Diferencia y examen de una versión. */
  private final ModerationPolicyPreviewService previews;

  /** @param authorizationParam autorización de la API admin del corpus
   * @param completionParam estado y completado de las respuestas
   * @param calibrationParam calibración con lo guardado
   * @param previewParam diferencia y examen de una versión */
  public ModerationPolicyCalibrationController(
      ModerationCorpusAuthorization authorizationParam,
      ModerationResponseCompletionService completionParam,
      ModerationPolicyCalibrationService calibrationParam,
      ModerationPolicyPreviewService previewParam) {
    this.authorization = authorizationParam;
    this.completion = completionParam;
    this.calibration = calibrationParam;
    this.previews = previewParam;
  }

  /** @return por proveedor, qué hay guardado, qué falta y si hay una corrida */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.policy.read",
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @GetMapping(BASE + "/responses")
  public ModerationPolicyResponsesResponse responses() {
    authorization.requireReader();
    return ModerationPolicyCalibrationApiMapper.toResponses(completion.status());
  }

  /** Confirma y completa en segundo plano las respuestas que faltan.
   * @param request proveedor, set y las llamadas que el ADMIN vio que faltaban
   * @return 202 con el estado, con la corrida en curso */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.policy.write",
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PostMapping(BASE + "/responses/completions")
  public ResponseEntity<ModerationPolicyResponsesResponse> complete(
      @Valid @RequestBody ModerationPolicyCompletionRequest request) {
    authorization.requirePermittedUserOrManager();
    return ResponseEntity.status(HttpStatus.ACCEPTED).body(
        ModerationPolicyCalibrationApiMapper.toResponses(completion.complete(request.provider(),
            CompletionScope.valueOf(request.dataset()), request.confirmedCalls())));
  }

  /** @return lo recomendado por proveedor con las respuestas guardadas */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.policy.write",
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PostMapping(BASE + "/calibrations")
  public ModerationPolicyCalibrationResponse calibrate() {
    authorization.requirePermittedUserOrManager();
    return ModerationPolicyCalibrationApiMapper.toCalibration(calibration.calibrate());
  }

  /** @param version versión a examinar
   * @return la diferencia con la que rige y el examen contra su golden pareado */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.policy.read",
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @GetMapping(BASE + "/versions/{version}/preview")
  public ModerationPolicyPreviewResponse preview(@PathVariable("version") int version) {
    authorization.requireReader();
    return ModerationPolicyCalibrationApiMapper.toPreview(previews.preview(version));
  }
}

package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.RubricAuthoringDtos;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.RubricAuthoringDtos.GoldenSetConfirmationRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.RubricAuthoringDtos.GoldenSetConfirmationResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.DetailedPromptEnabled;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.GoldenSetConfirmationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.InstitutionalAuthoringService;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidRubricBundleException;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.InstitutionalOwner;
import java.net.URI;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Casos de prueba nuevos para una plantilla institucional publicada: publica
 * el golden set institucional, actualiza el perfil y lanza la corrida. */
@RestController
@DetailedPromptEnabled
@RequestMapping("${app.api.private-path}/admin/rubric-templates/{versionId}/golden-set-confirmations")
public class AdminGoldenSetConfirmationController {
  /** Cabecera de idempotencia. */
  private static final String IDEMPOTENCY_KEY = "Idempotency-Key";

  /** Confirmación institucional. */
  private final InstitutionalAuthoringService confirmation;
  /** Identidad del llamador. */
  private final GoldenSetAuthorization authorization;
  /** Prefijo de las rutas privadas. */
  private final String privatePath;

  /** @param confirmationParam confirmación institucional
   * @param authorizationParam identidad del llamador
   * @param privatePathParam prefijo de las rutas privadas */
  public AdminGoldenSetConfirmationController(InstitutionalAuthoringService confirmationParam,
      GoldenSetAuthorization authorizationParam, @Value("${app.api.private-path}") String privatePathParam) {
    this.confirmation = confirmationParam;
    this.authorization = authorizationParam;
    this.privatePath = privatePathParam;
  }

  /** @param versionId plantilla institucional publicada
   * @param idempotencyKey clave obligatoria
   * @param requestId correlación del pedido
   * @param traceparent traza W3C
   * @param request origen MANUAL, nombre y casos
   * @return 201 con golden set publicado y corrida */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AdminRubricAuthoringController.TEMPLATE_WRITE, legacyRoles = {ADMIN_ROLE})
  @PostMapping
  public ResponseEntity<GoldenSetConfirmationResponse> confirm(@PathVariable UUID versionId,
      @RequestHeader(value = IDEMPOTENCY_KEY, required = false) UUID idempotencyKey,
      @RequestHeader(value = "X-Request-Id", required = false) String requestId,
      @RequestHeader(value = "traceparent", required = false) String traceparent,
      @RequestBody GoldenSetConfirmationRequest request) {
    CallerIdentity actor = authorization.requireHumanAdminOrInstitutionalManager();
    if (idempotencyKey == null) {
      throw CatalogCodes.unprocessable("Falta la clave de idempotencia", IDEMPOTENCY_KEY,
          CatalogCodes.VALIDATION_REQUIRED, Map.of());
    }
    var traced = new CallerIdentity(actor.serviceId(), actor.delegatedUserId(), requestId, traceparent, actor.user());
    try {
      var done = confirmation.confirmGoldenSet(new GoldenSetConfirmationService.Confirmation(InstitutionalOwner.current(),
          versionId, request.origin(), request.name(), request.goldenCases(), idempotencyKey),
          request.deploymentId(), traced);
      String run = AdminRubricAuthoringController.runLink(privatePath, done.calibrationRunId());
      return ResponseEntity.created(URI.create(run)).body(new GoldenSetConfirmationResponse(
          done.goldenSetVersionId(), done.calibrationRunId(), done.state(), Map.of("calibration_run", run)));
    } catch (InvalidRubricBundleException invalid) {
      throw RubricAuthoringDtos.coded(invalid);
    }
  }
}

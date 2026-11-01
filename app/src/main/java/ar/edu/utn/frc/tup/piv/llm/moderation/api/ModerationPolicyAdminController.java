package ar.edu.utn.frc.tup.piv.llm.moderation.api;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.ProblemDetailsFactory;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.moderation.api.dto.ModerationPolicyActivationRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.api.dto.ModerationPolicyActivationResponse;
import ar.edu.utn.frc.tup.piv.llm.moderation.api.dto.ModerationPolicyActivationsResponse;
import ar.edu.utn.frc.tup.piv.llm.moderation.api.dto.ModerationPolicyVersionRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.api.dto.ModerationPolicyVersionResponse;
import ar.edu.utn.frc.tup.piv.llm.moderation.api.dto.ModerationPolicyVersionsResponse;
import ar.edu.utn.frc.tup.piv.llm.moderation.api.mapper.ModerationPolicyApiMapper;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.ActivePolicyReloader;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.ModerationPolicyService;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.ActivatePolicyCommand;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.ChangeContext;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** API admin de las versiones de política de moderación (MOD-H10a). Mismo
 * acceso que el corpus: ADMIN del Back Office con el scope
 * {@code llm.moderation-corpus.manage}. Una versión no se edita ni se borra;
 * activar y volver atrás son la misma operación. */
@RestController
public class ModerationPolicyAdminController {
  /** Scope de servicio que acepta el contrato de estas rutas. */
  private static final String SERVICE_SCOPE = "llm.moderation-corpus.manage";


  /** Ruta base bajo el prefijo del Gateway (H01-06). */
  private static final String BASE =
      "${app.api.private-path:/api/llm}/admin/moderation/policy";

  /** Exige ADMIN y el scope del corpus. */
  private final ModerationCorpusAuthorization authorization;
  /** Casos de uso de las versiones de política. */
  private final ModerationPolicyService service;
  /** Refresca la política de esta instancia al activar. */
  private final ActivePolicyReloader reloader;

  /** @param authorizationParam autorización de la API admin del corpus
   * @param serviceParam casos de uso de las versiones de política
   * @param reloaderParam recargador de la política activa */
  public ModerationPolicyAdminController(ModerationCorpusAuthorization authorizationParam,
      ModerationPolicyService serviceParam, ActivePolicyReloader reloaderParam) {
    this.authorization = authorizationParam;
    this.service = serviceParam;
    this.reloader = reloaderParam;
  }

  /** @return las versiones, de la más nueva a la más vieja, y cuál rige */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.policy.read",
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @GetMapping(BASE + "/versions")
  public ModerationPolicyVersionsResponse versions() {
    authorization.requireReader();
    return ModerationPolicyApiMapper.toVersions(service.activeVersion(), service.versions());
  }

  /** Guarda una versión sin activarla.
   * @param request umbrales, mapas del proveedor y motivo
   * @return 201 con la versión guardada */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.policy.write",
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PostMapping(BASE + "/versions")
  public ResponseEntity<ModerationPolicyVersionResponse> createVersion(
      @Valid @RequestBody ModerationPolicyVersionRequest request) {
    CallerIdentity caller = authorization.requirePermittedUserOrManager();
    return ResponseEntity.status(HttpStatus.CREATED).body(ModerationPolicyApiMapper.toVersion(
        service.createFromCorpus(ModerationPolicyApiMapper.toCommand(request,
            new ChangeContext(request.reason(), caller.delegatedUserId())))));
  }

  /** @return el registro de activaciones, de la más nueva a la más vieja */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.policy.read",
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @GetMapping(BASE + "/activations")
  public ModerationPolicyActivationsResponse activations() {
    authorization.requireReader();
    return ModerationPolicyApiMapper.toActivations(service.activations());
  }

  /** Activa una versión o vuelve atrás. Esta instancia toma el cambio al
   * terminar; las demás, en su próxima consulta.
   * @param idempotencyKey UUID que identifica el pedido; obligatorio
   * @param request versión, la que el ADMIN vio vigente y motivos
   * @return 201 con la activación registrada */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.policy.write",
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PostMapping(BASE + "/activations")
  public ResponseEntity<ModerationPolicyActivationResponse> activate(
      @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
      @Valid @RequestBody ModerationPolicyActivationRequest request) {
    CallerIdentity caller = authorization.requirePermittedUserOrManager();
    var activation = service.activate(new ActivatePolicyCommand(request.version(),
        request.expectedActiveVersion(),
        new ChangeContext(request.reason(), caller.delegatedUserId()),
        request.exceptionReason(), parseKey(idempotencyKey)));
    reloader.refresh();
    return ResponseEntity.status(HttpStatus.CREATED)
        .body(ModerationPolicyApiMapper.toActivation(activation));
  }

  private static String parseKey(String text) {
    try {
      return UUID.fromString(text == null ? "" : text.trim()).toString();
    } catch (IllegalArgumentException exception) {
      throw ProblemDetailsFactory.invalidFields(
          "Idempotency-Key es obligatoria y debe ser un UUID",
          List.of(
              ProblemDetailsFactory.validationError(
                  "Idempotency-Key", LlmErrorCode.VALIDATION_INVALID_FORMAT)),
          exception);
    }
  }
}

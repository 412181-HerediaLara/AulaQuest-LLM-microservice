package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GatewayIdentitySupport;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.HumanPrincipalSupport;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.AssignmentWarningView;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelAssignmentService;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.List;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Consulta y edición de qué modelo atiende a cada función de IA.
 */
@RestController
@RequestMapping("${app.api.private-path}/model-assignments")
public class ModelAssignmentController {
  /** Scope de servicio que acepta el contrato de estas rutas. */
  private static final String SERVICE_SCOPE = "llm.model-assignment.manage";

  /**
   * Resuelve la identidad del llamador a partir de las cabeceras.
   */
  private final ModelAssignmentService assignments;
  /**
   * Identificador del servicio administrativo confiable.
   */
  private final String trustedService;
  /**
   * Scope de autorización requerido.
   */
  private final String requiredScope;
  /**
   * Servicios que pueden delegar el rol ADMIN.
   */
  private final Set<String> adminDelegatingServices;

  /** @param assignmentsParam servicio de asignaciones
   * @param trustedServiceParam id del servicio confiable
   * @param requiredScopeParam scope requerido
   * @param adminDelegatingServicesParam servicios que delegan ADMIN (coma) */
  public ModelAssignmentController(ModelAssignmentService assignmentsParam,
      @Value("${llm.gateway.trusted-service}") String trustedServiceParam,
      @Value("${llm.gateway.model-assignment-required-scope}") String requiredScopeParam,
      @Value("${llm.gateway.admin-delegating-services:}") String adminDelegatingServicesParam) {
    this.assignments = assignmentsParam;
    this.trustedService = trustedServiceParam;
    this.requiredScope = requiredScopeParam;
    this.adminDelegatingServices = GatewayIdentitySupport.parseServices(adminDelegatingServicesParam);
  }

  /**
   * Obtiene el modelo asignado a una función del gateway. en {@code null} si no
   * tiene modelo asignado. {@code function} no es una función
   * @param function nombre de la función (p. ej. "tutor", "evaluator").
   * @return la asignación vigente para la función, con {@code
   *     model_deployment_id}
   * @throws ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException si
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.catalog.read",
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @GetMapping("/{function}")
  public Assignment get(@PathVariable String function) {
    authorize();
    return new Assignment(principal(assignments.load(parse(function))));
  }

  private static UUID principal(java.util.Optional<ModelCandidateChainPort.RuntimeChain> chain) {
    return chain.map(value -> value.candidates().getFirst().deployment().id()).orElse(null);
  }

  /** Borra el modelo global del agente: queda sin modelo y, en los cursos
   * que no lo personalizan, apagado (ya no vuelve al del Tutor). Solo existe
   * para el agente; en las demás funciones la ruta no existe (405).
   * @return la asignación después de borrar: sin modelo */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.catalog.write",
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @DeleteMapping("/agent")
  public Assignment deleteAgent() {
    authorize();
    assignments.resetGlobal(ModelFunction.AGENT);
    return get(ModelFunction.AGENT.name());
  }

  /** @param function nombre de la función a asignar.
   * @param body modelo a asignar.
   * @param idempotencyKey clave de idempotencia para evitar asignaciones
   * @return la asignación aplicada.
   * @throws ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException si
   *     {@code function} no es una función */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.catalog.write",
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PutMapping("/{function}")
  public Assignment put(
      @PathVariable String function,
      @RequestBody Assignment body,
      @RequestHeader("Idempotency-Key") UUID idempotencyKey) {
    var actor = authorize();
    if (body.modelDeploymentId() == null) {
      throw CatalogCodes.unprocessable("modelDeploymentId es obligatorio", "model_deployment_id",
          CatalogCodes.VALIDATION_REQUIRED, Map.of());
    }
    var outcome = assignments.replaceSingle(parse(function), body.modelDeploymentId(), actor);
    // inherited_from viaja siempre nulo: no se repite el que mande el cliente.
    return new Assignment(body.modelDeploymentId(), null,
        outcome == null ? null : AssignmentWarningView.of(outcome.warning()));
  }

  /** @param function valor de la ruta de función
   * @return configuración de candidatos de TUTOR o de la moderación social */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.catalog.read",
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @GetMapping("/{function}/candidates")
  public CandidateResponse candidates(@PathVariable String function) {
    authorize();
    ModelFunction parsed = withCandidates(parse(function));
    var chain = assignments.load(parsed).orElseThrow(() -> LlmErrorCode.LLM_MODEL_NOT_ASSIGNED
        .exceptionWithStatus(HttpStatus.NOT_FOUND, "La función no tiene modelo asignado"));
    var principal = chain.candidates().getFirst();
    return new CandidateResponse(parsed.name(), chain.enabled(), principal.deployment().id(),
        chain.candidates().stream().skip(1).map(candidate -> new BackupEntry(candidate.deployment().id(),
            candidate.priority())).toList());
  }

  /** @param function valor de la ruta de función
   * @param body cadena de candidatos
   * @param idempotencyKey clave de la solicitud
   * @return configuración de candidatos persistida */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.catalog.write",
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PutMapping("/{function}/candidates")
  public CandidateResponse putCandidates(@PathVariable String function, @Valid @RequestBody CandidatePutRequest body,
      @RequestHeader("Idempotency-Key") UUID idempotencyKey) {
    var actor = authorize();
    ModelFunction parsed = withCandidates(parse(function));
    var result = assignments.replaceCandidates(parsed, body.principalModelDeploymentId(),
        body.backups().stream().map(value -> new ModelAssignmentService.Backup(value.modelDeploymentId(),
            value.priority())).toList(), actor);
    return new CandidateResponse(result.function().name(), result.enabled(), result.principalModelDeploymentId(),
        result.backups().stream().map(value -> new BackupEntry(value.modelDeploymentId(), value.priority())).toList());
  }

  private ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity authorize() {
    if (HumanPrincipalSupport.isHumanCaller()) {
      return HumanPrincipalSupport.requireUser();
    }
    return GatewayIdentitySupport.requireAdminAndScope(
        trustedService, requiredScope, adminDelegatingServices);
  }

  private static ModelFunction withCandidates(ModelFunction function) {
    if (!function.supportsBackups()) {
      throw LlmErrorCode.LLM_CHAIN_FUNCTION_NOT_SUPPORTED.exception(
          "La cadena de candidatos no está disponible para esta función",
          Map.of("function", function.name()));
    }
    return function;
  }

  private ModelFunction parse(String raw) {
    String normalized = raw.toUpperCase(Locale.ROOT);
    return java.util.Arrays.stream(ModelFunction.values())
        .filter(ModelFunction::assignable)
        .filter(function -> function.name().equals(normalized))
        .findFirst()
        .orElseThrow(() -> CourseModelAssignmentController.unknownFunction(raw, "function", null));
  }

  /** @param modelDeploymentId deployment asignado
   * @param inheritedFrom siempre nulo desde la 4.95.0
   * @param warning advertencia que no bloquea (el segundo evaluador es de la
   *     misma familia que el principal); ausente si no hay */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record Assignment(@JsonProperty("model_deployment_id") UUID modelDeploymentId,
                           @JsonProperty("inherited_from") String inheritedFrom,
                           @JsonInclude(JsonInclude.Include.NON_NULL) AssignmentWarningView warning) {
    /** Sin herencia: {@code inherited_from} viaja siempre nulo (4.95.0).
     * @param modelDeploymentIdParam deployment asignado */
    public Assignment(UUID modelDeploymentIdParam) {
      this(modelDeploymentIdParam, null, null);
    }

    /** Pedido o lectura sin advertencia.
     * @param modelDeploymentIdParam deployment asignado
     * @param inheritedFromParam siempre nulo */
    public Assignment(UUID modelDeploymentIdParam, String inheritedFromParam) {
      this(modelDeploymentIdParam, inheritedFromParam, null);
    }
  }

  public record BackupEntry(
      @NotNull @JsonProperty("model_deployment_id") UUID modelDeploymentId,
      @NotNull Integer priority) { }

  public record CandidatePutRequest(
      @NotNull @JsonProperty("principal_model_deployment_id") UUID principalModelDeploymentId,
      @NotNull List<@Valid BackupEntry> backups) { }

  public record CandidateResponse(String function, boolean enabled,
                                  @JsonProperty("principal_model_deployment_id") UUID principalModelDeploymentId,
                                  List<BackupEntry> backups) { }
}

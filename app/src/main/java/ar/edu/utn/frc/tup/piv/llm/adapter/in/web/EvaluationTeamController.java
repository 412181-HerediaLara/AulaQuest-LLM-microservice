package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.AssignmentWarningView;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.provider.DeploymentResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GatewayIdentitySupport;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.HumanPrincipalSupport;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluationTeamReadPort.Member;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationTeamReadService;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationTeamReadService.Slot;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Lectura del equipo de evaluación y calibración de la organización del
 * request, para la pantalla de administración. Solo mapea. */
@RestController
@RequestMapping("${app.api.private-path}/model-assignments/evaluation-team")
public class EvaluationTeamController {
  /** Scope de servicio que acepta el contrato de estas rutas. */
  private static final String SERVICE_SCOPE = "llm.model-assignment.manage";

  /** Lectura del equipo. */
  private final EvaluationTeamReadService team;
  /** Identificador del servicio administrativo confiable. */
  private final String trustedService;
  /** Scope de autorización requerido. */
  private final String requiredScope;
  /** Servicios que pueden delegar el rol ADMIN. */
  private final Set<String> adminDelegatingServices;

  /** @param teamParam lectura del equipo
   * @param trustedServiceParam id del servicio confiable
   * @param requiredScopeParam scope requerido
   * @param adminDelegatingServicesParam servicios que delegan ADMIN (coma) */
  public EvaluationTeamController(EvaluationTeamReadService teamParam,
      @Value("${llm.gateway.trusted-service}") String trustedServiceParam,
      @Value("${llm.gateway.model-assignment-required-scope}") String requiredScopeParam,
      @Value("${llm.gateway.admin-delegating-services:}") String adminDelegatingServicesParam) {
    this.team = teamParam;
    this.trustedService = trustedServiceParam;
    this.requiredScope = requiredScopeParam;
    this.adminDelegatingServices = GatewayIdentitySupport.parseServices(adminDelegatingServicesParam);
  }

  /** @return el evaluador principal, el segundo evaluador, el árbitro y el
   *     copiloto de la organización, con credencial, modelo, límites y la
   *     advertencia de familia */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.catalog.read",
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @GetMapping
  public EvaluationTeamResponse get() {
    if (HumanPrincipalSupport.isHumanCaller()) {
      HumanPrincipalSupport.requireUser();
    } else {
      GatewayIdentitySupport.requireAdminAndScope(trustedService, requiredScope, adminDelegatingServices);
    }
    var view = team.read();
    return new EvaluationTeamResponse(view.members().stream().map(EvaluationTeamController::member).toList(),
        AssignmentWarningView.of(view.warning()));
  }

  private static MemberResponse member(Slot slot) {
    String function = slot.function().name().toLowerCase(Locale.ROOT);
    Member assigned = slot.assigned();
    if (assigned == null) {
      return new MemberResponse(function, null, null, null, null, null, false, null);
    }
    Map<String, String> capabilities = new HashMap<>();
    if (assigned.contextWindowTokens() != null) {
      capabilities.put("context_window_tokens", assigned.contextWindowTokens());
    }
    if (assigned.limitsSource() != null) {
      capabilities.put("source", assigned.limitsSource());
    }
    // La certificación se deriva con la misma regla que la lista de credenciales.
    var limits = new DeploymentResponse(assigned.deploymentId(), assigned.credentialId(), assigned.providerKey(),
        assigned.credentialName(), assigned.modelId(), null, null, null, null, capabilities, false, null);
    return new MemberResponse(function, assigned.deploymentId(), assigned.credentialId(),
        assigned.credentialName(), assigned.providerKey(), assigned.modelId(), limits.limitsCertified(),
        limits.limitsSource());
  }

  /** @param members las cuatro funciones, en orden
   * @param warning misma familia entre el principal y el segundo evaluador;
   *     ausente si no hay */
  public record EvaluationTeamResponse(List<MemberResponse> members,
                                       @JsonInclude(JsonInclude.Include.NON_NULL) AssignmentWarningView warning) { }

  // Una función del equipo; sin modelo, todo salvo la función viaja nulo o falso.
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record MemberResponse(String function,
                               @JsonProperty("model_deployment_id") UUID modelDeploymentId,
                               @JsonProperty("credential_id") UUID credentialId,
                               @JsonProperty("credential_name") String credentialName,
                               @JsonProperty("provider_key") String providerKey,
                               @JsonProperty("model_id") String modelId,
                               @JsonProperty("limits_certified") boolean limitsCertified,
                               @JsonProperty("limits_source") String limitsSource) { }
}

package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.service.ToolCallingVerificationService;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.UUID;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Verifies that a deployment answers with a structured tool call, the requirement
 * to assign it to a function that sends tools (the code agent). */
@RestController
@RequestMapping("${app.api.private-path}/admin")
public class DeploymentToolCallingController {
  /** Authorization rule of the provider writes. */
  private static final String AUTHZ_PERMISSION_LLM_PROVIDER_WRITE = "llm.provider.write";
  /** Back Office service scope of the credential routes. */
  private static final String BACK_OFFICE_SCOPE = "llm.golden-set.manage";

  /** Probes and records the verification. */
  private final ToolCallingVerificationService service;
  /** Identity of the caller. */
  private final GoldenSetAuthorization authorization;

  /** @param serviceParam probes and records the verification
   * @param authorizationParam caller identity */
  public DeploymentToolCallingController(ToolCallingVerificationService serviceParam,
      GoldenSetAuthorization authorizationParam) {
    this.service = serviceParam;
    this.authorization = authorizationParam;
  }

  /** Result of the probe.
   * @param deploymentId verified deployment
   * @param toolCallsVerified whether a valid tool call was obtained
   * @param reason why not, or {@code null} when verified */
  public record ToolCallingVerification(
      @JsonProperty("deployment_id") UUID deploymentId,
      @JsonProperty("tool_calls_verified") boolean toolCallsVerified,
      String reason) { }

  /** Sends one request with a trivial tool and records the deployment as verified
   * only when it answers with a structured call to that tool.
   * @param id deployment to verify
   * @return whether the deployment passed, and why not otherwise */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_PROVIDER_WRITE,
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {AUTHZ_PERMISSION_LLM_PROVIDER_WRITE, BACK_OFFICE_SCOPE})
  @PostMapping("/deployments/{id}/verify-tool-calling")
  public ToolCallingVerification verify(@PathVariable UUID id) {
    if (authorization.isHumanCaller()) {
      authorization.requirePermittedAccount();
    } else {
      authorization.require();
    }
    var outcome = service.verify(id);
    return new ToolCallingVerification(id, outcome.verified(), outcome.reason());
  }
}

package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ToolCallingVerificationPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** A function that sends tools to the model only accepts deployments that already
 * returned a structured tool call. Applied to new assignments (global, course and
 * backups); assignments that already exist are left as they are. */
@Component
public class ToolCallingGuard {
  /** Where the verification of each deployment is kept. */
  private final ToolCallingVerificationPort verifications;

  /** @param verificationsParam verification state of the deployments */
  public ToolCallingGuard(ToolCallingVerificationPort verificationsParam) {
    this.verifications = verificationsParam;
  }

  /** @param function function the deployments are being assigned to
   * @param deploymentIds principal and backups of the assignment
   * @throws CodedException {@code LLM_DEPLOYMENT_TOOL_CALLING_UNVERIFIED} (409) when
   *     the function uses tools and any deployment was not verified */
  public void require(ModelFunction function, Collection<UUID> deploymentIds) {
    if (!function.usesTools() || deploymentIds.isEmpty()) {
      return;
    }
    List<UUID> missing = verifications.unverified(deploymentIds).stream().sorted().toList();
    if (!missing.isEmpty()) {
      throw new CodedException(CatalogCodes.LLM_DEPLOYMENT_TOOL_CALLING_UNVERIFIED,
          "El modelo debe pasar la verificación de tool calling antes de asignarse a esta función",
          Map.of("function", function.name(), "deploymentIds", missing));
    }
  }
}

package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** M2M authorization for the authoring copilot: trusted services, literal
 * scope and delegated teacher. The list defaults to Practical, which already
 * verified challenge ownership, and configuration can restrict or extend it. */
@Component
public class AuthoringGatewayAuthorization {
  /** Trusted services (comma-separated), defaulting to Practical. */
  private final Set<String> trustedServices;
  /** Required scope. */
  private final String requiredScope;

  /**
   * @param trustedServicesParam trusted services, comma-separated
   * @param requiredScopeParam required scope
   */
  public AuthoringGatewayAuthorization(
      @Value("${llm.authoring.trusted-service:practical-challenge-service}")
          String trustedServicesParam,
      @Value("${llm.authoring.required-scope:llm.generator.manage}")
          String requiredScopeParam) {
    this.trustedServices =
        new HashSet<>(
            Arrays.stream(trustedServicesParam.split(","))
                .map(String::strip)
                .filter(value -> !value.isEmpty())
                .collect(Collectors.toSet()));
    this.requiredScope = requiredScopeParam;
  }

  /** @return the delegated teacher identity
   * @throws ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException 401/403 */
  public CallerIdentity require() {
    return GatewayIdentitySupport.requireServiceAndScope(trustedServices, requiredScope);
  }
}

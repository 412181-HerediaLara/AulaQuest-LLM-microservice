package ar.edu.utn.frc.tup.piv.llm.adapter.out.http;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GatewayIdentitySupport;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.HumanPrincipalSupport;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillAuthorizationPort;
import java.util.UUID;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

/** Resolves administrative authority from Gateway identity headers. */
@Component
public class GatewayRoleAdminAuthorizationAdapter implements SkillAuthorizationPort {
  /** Explicit constructor required by the configured PMD rules for component classes. */
  @SuppressWarnings("PMD.UnnecessaryConstructor") // Spring creates this stateless component.
  public GatewayRoleAdminAuthorizationAdapter() {
    // Spring creates this stateless component without collaborators.
  }

  /** {@inheritDoc} */
  @Override
  public boolean isAdmin(UUID userId, CallerIdentity caller) {
    Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
    if (userId == null || authentication == null || !HumanPrincipalSupport.isHumanCaller()
        || !userId.toString().equals(authentication.getName())) {
      return false;
    }
    return GatewayIdentitySupport.detailsOf(authentication).userRoles().contains("ADMIN");
  }
}

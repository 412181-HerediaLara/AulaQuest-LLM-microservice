package ar.edu.utn.frc.tup.piv.llm.adapter.out.http;

import ar.edu.utn.frc.tup.p4.authz.AuthzIdentity;
import ar.edu.utn.frc.tup.p4.authz.AuthzProperties;
import ar.edu.utn.frc.tup.p4.authz.PermissionDeniedException;
import ar.edu.utn.frc.tup.p4.authz.PermissionEvaluator;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.HumanPrincipalSupport;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillAuthorizationPort;
import java.util.UUID;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

/**
 * Resolves the skill administration authority from the permission the person
 * holds.
 */
@Component
public class PermissionSkillAdministrationAdapter implements SkillAuthorizationPort {
  /** Permission that grants administering the skill catalogue. */
  static final String SKILL_ADMIN_PERMISSION = "llm.skill-admin.write";
  /** Legacy role fallback while the authz starter runs off the permission source. */
  private static final String[] LEGACY_ROLES = {"ADMIN"};

  /** Evaluator of the authz starter. */
  private final PermissionEvaluator evaluator;
  /** Starter properties, for the identity header names. */
  private final AuthzProperties properties;

  /** @param evaluatorParam evaluator of the authz starter
   * @param propertiesParam starter properties */
  public PermissionSkillAdministrationAdapter(
      PermissionEvaluator evaluatorParam, AuthzProperties propertiesParam) {
    this.evaluator = evaluatorParam;
    this.properties = propertiesParam;
  }

  /** {@inheritDoc} */
  @Override
  public boolean holdsSkillAdministration(UUID userId, CallerIdentity caller) {
    Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
    if (userId == null || authentication == null || !HumanPrincipalSupport.isHumanCaller()
        || !userId.toString().equals(authentication.getName())) {
      return false;
    }
    try {
      evaluator.require(AuthzIdentity.current(properties.getHeaders()), SKILL_ADMIN_PERMISSION, LEGACY_ROLES);
      return true;
    } catch (PermissionDeniedException denied) {
      return false;
    }
  }
}

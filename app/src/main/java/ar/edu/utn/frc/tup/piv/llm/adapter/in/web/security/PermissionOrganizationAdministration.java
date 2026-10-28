package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security;

import ar.edu.utn.frc.tup.p4.authz.AuthzIdentity;
import ar.edu.utn.frc.tup.p4.authz.AuthzProperties;
import ar.edu.utn.frc.tup.p4.authz.PermissionDeniedException;
import ar.edu.utn.frc.tup.p4.authz.PermissionEvaluator;
import org.springframework.stereotype.Component;

/**
 * Resolves the organization administration from the {@code
 * llm.course-admin.write} permission.
 */
@Component
public class PermissionOrganizationAdministration implements OrganizationAdministration {
  /** Catalogue code held by the organization administrator. */
  public static final String COURSE_ADMIN_PERMISSION = "llm.course-admin.write";

  /** Roles that hold the code while the starter is not enforcing the catalogue. */
  private static final String[] LEGACY_ROLES = {"ADMIN"};

  /** Evaluates the permission of the request identity. */
  private final PermissionEvaluator evaluator;

  /** Names of the trusted identity headers. */
  private final AuthzProperties properties;

  /**
   * @param evaluatorParam permission evaluator of the authz starter
   * @param propertiesParam header names of the starter
   */
  public PermissionOrganizationAdministration(
      PermissionEvaluator evaluatorParam, AuthzProperties propertiesParam) {
    this.evaluator = evaluatorParam;
    this.properties = propertiesParam;
  }

  /**
   * Holds only for a person whose permissions include {@link
   * #COURSE_ADMIN_PERMISSION}.
   * @return true when the person administers the organization
   */
  @Override
  public boolean holds() {
    if (!HumanPrincipalSupport.isHumanCaller()) {
      return false;
    }
    try {
      evaluator.require(AuthzIdentity.current(properties.getHeaders()), COURSE_ADMIN_PERMISSION, LEGACY_ROLES);
      return true;
    } catch (PermissionDeniedException denied) {
      return false;
    }
  }
}

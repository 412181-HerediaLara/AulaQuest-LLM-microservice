package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security;

import ar.edu.utn.frc.tup.p4.authz.AuthzIdentity;
import ar.edu.utn.frc.tup.p4.authz.AuthzProperties;
import ar.edu.utn.frc.tup.p4.authz.PermissionDeniedException;
import ar.edu.utn.frc.tup.p4.authz.PermissionEvaluator;
import org.springframework.stereotype.Component;

/** Any-of guard for the global AI admin reads: the read permission of the group (organization
 * admins) or its write permission (platform accounts, which do not hold the read codes). The
 * authz starter has no any-of, so the two codes are evaluated in turn by its own evaluator and
 * keep its mode, cache and decision log. */
@Component
public class AdminReadAuthorization {
  /** No legacy roles: global admin routes had no role fallback in the annotation form. */
  private static final String[] NO_LEGACY_ROLES = new String[0];

  /** Evaluator of the authz starter. */
  private final PermissionEvaluator evaluator;
  /** Starter properties, for the identity header names. */
  private final AuthzProperties properties;

  /** @param evaluatorParam evaluator of the authz starter
   * @param propertiesParam starter properties */
  public AdminReadAuthorization(PermissionEvaluator evaluatorParam, AuthzProperties propertiesParam) {
    this.evaluator = evaluatorParam;
    this.properties = propertiesParam;
  }

  /** Requires the read or the write permission of the group for the current request.
   * @param group admin group of the endpoint
   * @throws PermissionDeniedException when the caller holds neither permission */
  public void requireReadOrWrite(AdminGroup group) {
    AuthzIdentity identity = AuthzIdentity.current(properties.getHeaders());
    try {
      evaluator.require(identity, group.readCode(), NO_LEGACY_ROLES);
    } catch (PermissionDeniedException denied) {
      evaluator.require(identity, group.writeCode(), NO_LEGACY_ROLES);
    }
  }
}

package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import java.util.UUID;

/** Authorization boundary for the skill administration permission. */
public interface SkillAuthorizationPort {
  /**
   * @param userId human identity to authorize
   * @param caller trusted gateway identity
   * @return true when the matching human principal holds {@code
   *     llm.skill-admin.write}
   */
  boolean holdsSkillAdministration(UUID userId, CallerIdentity caller);
}

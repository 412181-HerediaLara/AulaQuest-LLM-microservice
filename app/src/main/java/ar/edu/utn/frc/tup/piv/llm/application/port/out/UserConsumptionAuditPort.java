package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import java.util.UUID;

/** Records access to the user consumption view. */
public interface UserConsumptionAuditPort {
  /** @param action event action
   * @param resourceType audited resource type
   * @param resourceId audited resource identifier
   * @param actor trusted caller
   * @param details safe audit details in JSON
   */
  void record(String action, String resourceType, UUID resourceId, CallerIdentity actor,
      String details);
}

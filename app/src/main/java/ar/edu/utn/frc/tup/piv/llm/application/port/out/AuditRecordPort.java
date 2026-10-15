package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import java.util.UUID;

/** Records a scoped administrative audit entry. */
public interface AuditRecordPort {
  /** @param action audit action
   * @param resourceType affected resource type
   * @param resourceId affected resource
   * @param actor trusted caller
   * @param details safe JSON details */
  void record(String action, String resourceType, UUID resourceId, CallerIdentity actor, String details);
}

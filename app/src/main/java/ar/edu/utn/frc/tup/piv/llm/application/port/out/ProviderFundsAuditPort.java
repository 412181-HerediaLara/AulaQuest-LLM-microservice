package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import java.util.UUID;

/** Records provider fund declarations for audit. */
public interface ProviderFundsAuditPort {
  /** @param action audit action
   * @param resourceType affected resource type
   * @param resourceId declared funds entry
   * @param actor trusted administrator
   * @param details safe JSON details */
  void record(String action, String resourceType, UUID resourceId, CallerIdentity actor, String details);
}

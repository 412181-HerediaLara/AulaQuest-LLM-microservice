package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import java.util.UUID;

/** Registra un evento de auditoría con su actor y detalle. */
public interface AuditLoggingPort {
  /** Records an administrative action with its actor and safe details.
   * @param action performed action
   * @param type affected resource type
   * @param resourceId affected resource
   * @param actor trusted actor identity
   * @param details safe event details */
  void record(String action, String type, UUID resourceId, CallerIdentity actor, String details);
}

package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import java.util.UUID;

/** Records rubric publication audit events. */
public interface RubricPublicationAuditPort {
  /** @param event action identifier
   * @param resourceType audited resource type
   * @param resourceId affected rubric version
   * @param actor trusted caller
   * @param details event details */
  void record(
      String event, String resourceType, UUID resourceId, CallerIdentity actor, String details);
}

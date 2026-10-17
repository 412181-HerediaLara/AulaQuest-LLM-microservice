package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import java.util.UUID;

/** Audit boundary for course rubric pack operations. */
public interface RubricPackAuditPort {
  /** @param event action identifier
   * @param resourceId affected pack or Golden Set
   * @param courseId owning course
   * @param actor trusted caller
   */
  void record(String event, UUID resourceId, UUID courseId, CallerIdentity actor);
}

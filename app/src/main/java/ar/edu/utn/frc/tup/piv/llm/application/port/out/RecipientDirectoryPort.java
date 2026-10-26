package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.notification.NotificationRequest.Role;
import java.util.List;
import java.util.UUID;

/** Authoritative recipient lookup via the platform Gateway. */
public interface RecipientDirectoryPort {
  /** Resolves recipients in the requested scope; absence is explicit.
   * @param courseCohortId affected cohort
   * @param role required role
   * @param subjectId optional known learner or clone author
   * @param correlation transport context
   * @return authorized recipient identifiers
   */
  List<UUID> resolve(UUID courseCohortId, Role role, UUID subjectId,
      NotificationPort.Correlation correlation);
}

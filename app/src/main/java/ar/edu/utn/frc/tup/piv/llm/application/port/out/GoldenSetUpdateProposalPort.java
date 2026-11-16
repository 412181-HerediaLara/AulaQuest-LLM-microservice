package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetUpdateProposal;
import java.util.List;
import java.util.UUID;

/** Reads and creates course proposals after a base Golden Set is published. */
public interface GoldenSetUpdateProposalPort {
  /** @param courseId course whose pending proposals are requested
   * @return pending proposals */
  List<GoldenSetUpdateProposal> pendingForCourse(UUID courseId);
}

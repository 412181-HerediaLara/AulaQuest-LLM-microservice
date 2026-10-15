package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetDetail;
import java.util.List;
import java.util.UUID;

/** Loads a batch of Golden Set versions owned by a course. */
public interface CourseGoldenSetDetailsPort {
  /** @param courseId course that owns the versions
   * @param versionIds requested versions
   * @return matching details in repository order
   */
  List<GoldenSetDetail> findDetails(UUID courseId, List<UUID> versionIds);
}

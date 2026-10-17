package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.util.List;
import java.util.UUID;

/** Authoritative course/cohort scope retained for an evaluator incident. */
public interface IncidentAffectedCoursesPort {

  /** Includes completed evaluations so recovery reaches every affected cohort.
   * @param incidentId evaluator incident identifier
   * @return distinct affected course/cohort identifiers
   */
  List<UUID> findAffectedCourses(UUID incidentId);
}

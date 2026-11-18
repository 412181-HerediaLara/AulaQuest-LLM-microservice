package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** Override of the practical grading budget of one course; without one the
 * platform default applies. */
public interface CoursePracticalGraderBudgetPort {
  /** @param organizationId organization of the course
   * @param courseId course
   * @return its override, if an admin saved one */
  Optional<CourseCap> find(UUID organizationId, UUID courseId);

  /** Saves or replaces the override of a course.
   * @param organizationId organization of the course
   * @param courseId course
   * @param cap cap and window to save
   * @param actor admin who changes it
   * @param at instant of the change */
  void put(UUID organizationId, UUID courseId, CourseCap cap, UUID actor, Instant at);

  /** @param organizationId organization of the course
   * @param courseId course
   * @return whether there was an override to remove */
  boolean delete(UUID organizationId, UUID courseId);

  /** @param capUsd cap of the course in the window, in USD
   * @param windowDays days the spend of the course is summed over */
  record CourseCap(BigDecimal capUsd, int windowDays) { }
}

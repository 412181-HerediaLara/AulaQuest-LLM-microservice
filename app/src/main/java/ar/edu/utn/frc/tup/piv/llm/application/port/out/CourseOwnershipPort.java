package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.util.UUID;

/** Confirms against Cursos which organization owns a course cohort. */
public interface CourseOwnershipPort {

  /** Outcome of asking the owner of a course. */
  enum Ownership {
    /** Courses confirmed that the organization owns the cohort. */
    OWNED,
    /** Courses answered that the cohort does not belong to that organization. */
    NOT_OWNED,
    /** The check could not be completed; the caller must retry, not claim. */
    UNAVAILABLE
  }

  /**
   * Verifies a course against the authoritative owner.
   *
   * @param courseCohortId course cohort to verify
   * @param organizationId organization that claims the course
   * @return the verification outcome
   */
  Ownership verify(UUID courseCohortId, UUID organizationId);
}

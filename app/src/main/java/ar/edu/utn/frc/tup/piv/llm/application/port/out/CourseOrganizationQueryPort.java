package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.util.Optional;
import java.util.UUID;

/** Reads a course owner previously verified with Courses. */
public interface CourseOrganizationQueryPort {
  /** @param courseId target course
   * @return persisted verified owner */
  Optional<UUID> find(UUID courseId);
}

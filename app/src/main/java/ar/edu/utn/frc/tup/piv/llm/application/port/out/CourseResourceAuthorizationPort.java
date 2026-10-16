package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import java.util.UUID;

/** Authorizes course-scoped teacher operations. */
public interface CourseResourceAuthorizationPort {
  /** Rejects callers without teacher access to the course.
   * @param courseId course whose teacher role is required
   * @param actor identity requesting teacher access */
  void requireCourseTeacher(UUID courseId, CallerIdentity actor);

  /** Rejects callers without mutation access to the course.
   * @param courseId course whose resources would be changed
   * @param actor identity requesting mutation access */
  void requireCourseMutation(UUID courseId, CallerIdentity actor);
}

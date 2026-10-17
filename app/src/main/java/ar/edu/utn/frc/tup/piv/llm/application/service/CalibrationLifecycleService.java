package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Coordinates authorized calibration profile lifecycle operations. */
@Service
public final class CalibrationLifecycleService {
  /** Courses service membership boundary. */
  private final CourseMembershipPort memberships;

  /** @param membershipsParam courses membership boundary */
  public CalibrationLifecycleService(CourseMembershipPort membershipsParam) {
    this.memberships = membershipsParam;
  }

  /** Requires an active teacher before a lifecycle command is accepted.
   * @param courseId course/cohort identifier
   * @param caller authenticated caller identity
   */
  public void requireTeacher(UUID courseId, CallerIdentity caller) {
    if (courseId == null || caller == null || caller.delegatedUserId() == null
        || !memberships.membership(courseId, caller.delegatedUserId(), caller).isActiveCourseTeacher()) {
      throw new CalibrationOperationNotAllowedException();
    }
  }

  /** Generic authorization failure for calibration lifecycle operations. */
  public static final class CalibrationOperationNotAllowedException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    /** Creates the generic authorization error without echoing request data. */
    public CalibrationOperationNotAllowedException() {
      super("La operación de calibración no está permitida");
    }
  }
}

package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationPresetService.CourseVisibilityException;
import java.util.List;
import java.util.UUID;

/** Resolves course scope for preset visibility without replicating course details. */
public final class CoursePresetAccess {
  private CoursePresetAccess() { }

  /** @param courseId optional requested course
   * @param actor authenticated caller
   * @param memberships course membership boundary
   * @return authorized course filter or an empty filter
   */
  public static List<UUID> authorizedCourseIds(
      UUID courseId, CallerIdentity actor, CourseMembershipPort memberships) {
    if (courseId == null) {
      return List.of();
    }
    if (actor == null || actor.delegatedUserId() == null
        || !memberships.membership(courseId, actor.delegatedUserId(), actor).isActiveCourseTeacher()) {
      throw new CourseVisibilityException("El actor no puede consultar presets del curso");
    }
    return List.of(courseId);
  }
}

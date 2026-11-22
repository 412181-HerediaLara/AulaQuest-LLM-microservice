package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.model.ActiveEvaluatorSkill;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

/** Reads and updates the active evaluator skills for a course. */
public interface EvaluatorCourseSkillsPort {
  /** Locks a course while its skills are being replaced.
   * @param courseId course whose skills will change
   */
  void lockCourse(UUID courseId);

  /** Reads active skills for a course.
   * @param courseId course to inspect
   * @return active skills ordered by the persistence adapter
   */
  List<ActiveEvaluatorSkill> findActiveSkills(UUID courseId);

  /** Replaces active skill keys visible to the caller.
   * @param courseId course to update
   * @param activeKeys keys to activate
   * @param callerUserId user allowed to activate private skills, or null
   */
  void updateCourseSkills(UUID courseId, Collection<String> activeKeys, UUID callerUserId);

  /** Replaces the active course-level attachments by exact versions.
   * @param courseId course to update
   * @param versionIds versions that stay active, in execution order */
  void replaceActiveAttachments(UUID courseId, List<UUID> versionIds);
}

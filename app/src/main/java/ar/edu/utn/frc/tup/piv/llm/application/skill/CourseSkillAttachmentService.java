package ar.edu.utn.frc.tup.piv.llm.application.skill;

import ar.edu.utn.frc.tup.piv.llm.application.model.ActiveEvaluatorSkill;
import ar.edu.utn.frc.tup.piv.llm.application.port.in.SkillManagementUseCase;
import ar.edu.utn.frc.tup.piv.llm.application.port.in.SkillManagementUseCase.Result;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluatorCourseSkillsPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillVersionPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationExpirationService;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.EvaluatorSkillSetVersion;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillAttachment;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillPromptSection;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillStateMachine;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Active skill versions of a course: read them and replace the whole set. */
@Service
public class CourseSkillAttachmentService {
  /** Attachments of a course. */
  private final SkillVersionPort versions;
  /** Course lock, active skills and replacement of the active set. */
  private final EvaluatorCourseSkillsPort courseSkills;
  /** Exact version projections. */
  private final SkillManagementUseCase management;
  /** Whether the course has a calibration that the change leaves outdated. */
  private final CalibrationExpirationService expiration;
  /** Size caps of a skill and of the course section. */
  private final SkillContextLimits limits;

  /** @param versionsParam attachment persistence
   * @param courseSkillsParam course lock and active-set replacement
   * @param managementParam version projections
   * @param expirationParam calibration lookup
   * @param limitsParam size caps */
  public CourseSkillAttachmentService(SkillVersionPort versionsParam,
      EvaluatorCourseSkillsPort courseSkillsParam, SkillManagementUseCase managementParam,
      CalibrationExpirationService expirationParam, SkillContextLimits limitsParam) {
    this.versions = versionsParam;
    this.courseSkills = courseSkillsParam;
    this.management = managementParam;
    this.expiration = expirationParam;
    this.limits = limitsParam;
  }

  /** Outcome of replacing the active set.
   * @param skills active versions after the change, without content
   * @param recalibrationRequired the set changed under a calibration */
  public record Replacement(List<Result> skills, boolean recalibrationRequired) { }

  /** @param courseId course
   * @return its active course-level versions in execution order */
  @Transactional(readOnly = true)
  public List<Result> active(UUID courseId) {
    return versions.findAttachments(courseId, null).stream()
        .filter(SkillAttachment::active)
        .sorted(Comparator.comparingInt(SkillAttachment::executionOrder))
        .map(attachment -> management.content(attachment.skillVersionId()))
        .toList();
  }

  /** Replaces the active set; repeated ids count once. A version that was not
   * active must be attachable and the whole section must fit its cap.
   * @param courseId course
   * @param versionIds versions that stay active, in order; may be empty
   * @return the resulting set and whether to recalibrate */
  @Transactional
  public Replacement replace(UUID courseId, List<UUID> versionIds) {
    courseSkills.lockCourse(courseId);
    Set<UUID> wanted = new LinkedHashSet<>(versionIds);
    Set<UUID> current = new LinkedHashSet<>();
    active(courseId).forEach(result -> current.add(result.skillVersionId()));
    List<SkillPromptSection.Entry> section = new java.util.ArrayList<>();
    for (UUID id : wanted) {
      Result result = management.content(id);
      if (!current.contains(id) && !SkillStateMachine.canAttach(result.state())) {
        throw new SkillManagementService.SkillSemanticValidationException(
            "La versión no está disponible para asociar");
      }
      section.add(new SkillPromptSection.Entry(result.name(), result.contentMarkdown()));
    }
    limits.requireSectionFits(section);
    EvaluatorSkillSetVersion before = skillSetOf(courseId);
    courseSkills.replaceActiveAttachments(courseId, List.copyOf(wanted));
    boolean changed = !before.equals(skillSetOf(courseId));
    return new Replacement(active(courseId), changed && expiration.hasActiveCalibration(courseId));
  }

  private EvaluatorSkillSetVersion skillSetOf(UUID courseId) {
    return EvaluatorSkillSetVersion.of(courseSkills.findActiveSkills(courseId).stream()
        .map((ActiveEvaluatorSkill skill) ->
            new EvaluatorSkillSetVersion.Skill(skill.skillKey(), skill.systemInstruction()))
        .toList());
  }
}

package ar.edu.utn.frc.tup.piv.llm.application.calibration;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDraftPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseResourceAuthorizationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillAuthorizationPort;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraft;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Central authorization policy for calibration resources. */
@Service
public class CalibrationResourceAuthorization {
  /** Stable not-found code that hides private resource existence. */
  private static final String PRIVATE_RESOURCE_NOT_FOUND = "CALIBRATION_RESOURCE_NOT_FOUND";
  /** Course membership authorization boundary. */
  private final CourseResourceAuthorizationPort courses;
  /** Draft ownership lookup. */
  private final CalibrationDraftPort drafts;
  /** Owner service ADMIN authority lookup. */
  private final SkillAuthorizationPort admins;

  /** Creates the authorization policy with its resource boundaries.
   * @param coursesParam course membership decision
   * @param draftsParam draft ownership lookup
   * @param adminsParam owner-service ADMIN authority
   */
  public CalibrationResourceAuthorization(
      CourseResourceAuthorizationPort coursesParam,
      CalibrationDraftPort draftsParam,
      SkillAuthorizationPort adminsParam) {
    this.courses = coursesParam;
    this.drafts = draftsParam;
    this.admins = adminsParam;
  }

  /** Requires an active teacher in the requested course.
   * @param courseId academic scope
   * @param actor trusted caller identity
   */
  public void requireCourseTeacher(UUID courseId, CallerIdentity actor) {
    courses.requireCourseTeacher(courseId, actor);
  }

  /** Requires an active teacher with write permission in the requested course.
   * @param courseId academic scope
   * @param actor trusted caller identity
   */
  public void requireCourseMutation(UUID courseId, CallerIdentity actor) {
    courses.requireCourseMutation(courseId, actor);
  }

  /** Resolves private draft with owner and course mutation permissions.
   * @param courseId expected course scope
   * @param draftId draft identifier
   * @param actor trusted caller identity
   * @return authorized draft
   */
  public CalibrationDraft requireDraftMutation(UUID courseId, UUID draftId, CallerIdentity actor) {
    CalibrationDraft draft = drafts.findById(draftId)
        .filter(candidate -> candidate.courseId().equals(courseId))
        .filter(candidate -> candidate.createdByUserId().equals(actorId(actor)))
        .orElseThrow(CalibrationResourceAuthorization::notFound);
    courses.requireCourseMutation(courseId, actor);
    return draft;
  }

  /** Resolves private draft with owner and stored course mutation permissions.
   * @param draftId draft identifier
   * @param actor trusted caller identity
   * @return authorized draft
   */
  public CalibrationDraft requireDraftMutation(UUID draftId, CallerIdentity actor) {
    CalibrationDraft draft = drafts.findById(draftId)
        .filter(candidate -> candidate.createdByUserId().equals(actorId(actor)))
        .orElseThrow(CalibrationResourceAuthorization::notFound);
    courses.requireCourseMutation(draft.courseId(), actor);
    return draft;
  }

  /** Resolves a private draft and requires owner and current course membership.
   * Existence is hidden from all actors who are not its owner.
   * @param courseId expected course scope
   * @param draftId draft identifier
   * @param actor trusted caller identity
   * @return authorized draft
   */
  public CalibrationDraft requireDraftOwner(UUID courseId, UUID draftId, CallerIdentity actor) {
    CalibrationDraft draft = drafts.findById(draftId)
        .filter(candidate -> candidate.courseId().equals(courseId))
        .filter(candidate -> candidate.createdByUserId().equals(actorId(actor)))
        .orElseThrow(CalibrationResourceAuthorization::notFound);
    courses.requireCourseTeacher(courseId, actor);
    return draft;
  }

  /** Requires owner and teacher authorization for a draft's stored academic scope.
   * @param draftId draft identifier
   * @param actor trusted caller identity
   * @return authorized draft
   */
  public CalibrationDraft requireDraftOwner(UUID draftId, CallerIdentity actor) {
    CalibrationDraft draft = drafts.findById(draftId)
        .filter(candidate -> candidate.createdByUserId().equals(actorId(actor)))
        .orElseThrow(CalibrationResourceAuthorization::notFound);
    courses.requireCourseTeacher(draft.courseId(), actor);
    return draft;
  }

  /** Requires the skill administration permission ({@code llm.skill-admin.write}).
   * @param actor trusted caller identity
   */
  public void requireSkillAdministration(CallerIdentity actor) {
    UUID userId = actorId(actor);
    if (!admins.holdsSkillAdministration(userId, actor)) {
      throw new CodedException(CatalogCodes.FORBIDDEN, "Skill administration permission required");
    }
  }

  /** Returns 404 for both absent and private resources.
   * @return not-found exception with the stable private-resource code
   */
  public static ResourceNotFoundException notFound() {
    return new ResourceNotFoundException(PRIVATE_RESOURCE_NOT_FOUND);
  }

  private static UUID actorId(CallerIdentity actor) {
    if (actor == null || actor.delegatedUserId() == null) {
      throw new CodedException(
          CatalogCodes.LLM_DELEGATED_IDENTITY_INVALID, "Calibration resource forbidden");
    }
    return actor.delegatedUserId();
  }
}

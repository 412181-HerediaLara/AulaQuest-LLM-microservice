package ar.edu.utn.frc.tup.piv.llm.application.calibration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDraftPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillAuthorizationPort;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraft;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraft.DraftIdentity;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraft.DraftProgress;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraft.DraftScope;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraft.DraftTimestamps;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraft.TargetType;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraftState;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class CalibrationResourceAuthorizationTest {

  private CourseAuthorization courses;
  private CalibrationDraftPort drafts;
  private SkillAuthorizationPort admins;
  private CalibrationResourceAuthorization authorization;

  private final UUID courseId = UUID.randomUUID();
  private final UUID ownerId = UUID.randomUUID();
  private final UUID strangerId = UUID.randomUUID();
  private final UUID draftId = UUID.randomUUID();

  private CallerIdentity ownerCaller;
  private CallerIdentity strangerCaller;

  @BeforeEach
  void setUp() {
    courses = mock(CourseAuthorization.class);
    drafts = mock(CalibrationDraftPort.class);
    admins = mock(SkillAuthorizationPort.class);
    authorization = new CalibrationResourceAuthorization(courses, drafts, admins);

    ownerCaller = new CallerIdentity("gateway", ownerId, "req-1", "trace-1");
    strangerCaller = new CallerIdentity("gateway", strangerId, "req-2", "trace-2");
  }

  private CalibrationDraft createDraft(UUID draftCourseId, UUID draftOwnerId) {
    Instant now = Instant.now();
    return new CalibrationDraft(
        new DraftIdentity(draftId, new DraftScope(draftCourseId, null), TargetType.COURSE, draftOwnerId),
        new DraftProgress(0, CalibrationDraftState.DRAFT, "{}"),
        new DraftTimestamps(now, now, null));
  }

  @Test
  void requireCourseTeacher_delegatesToCourseAuthorization() {
    authorization.requireCourseTeacher(courseId, ownerCaller);
    verify(courses).requireCourseTeacher(courseId, ownerCaller);
  }

  @Test
  void requireCourseMutation_delegatesToCourseAuthorization() {
    authorization.requireCourseMutation(courseId, ownerCaller);
    verify(courses).requireCourseMutation(courseId, ownerCaller);
  }

  @Test
  void requireDraftMutation_authorizedOwnerAndMutator_returnsDraft() {
    CalibrationDraft draft = createDraft(courseId, ownerId);
    when(drafts.findById(draftId)).thenReturn(Optional.of(draft));

    CalibrationDraft result = authorization.requireDraftMutation(courseId, draftId, ownerCaller);

    assertThat(result).isSameAs(draft);
    verify(courses).requireCourseMutation(courseId, ownerCaller);
  }

  @Test
  void requireDraftMutation_byDraftIdOnly_authorizedOwnerAndMutator_returnsDraft() {
    CalibrationDraft draft = createDraft(courseId, ownerId);
    when(drafts.findById(draftId)).thenReturn(Optional.of(draft));

    CalibrationDraft result = authorization.requireDraftMutation(draftId, ownerCaller);

    assertThat(result).isSameAs(draft);
    verify(courses).requireCourseMutation(courseId, ownerCaller);
  }

  @Test
  void requireCourseTeacher_whenCoursesThrows503_propagates503() {
    org.mockito.Mockito.doThrow(LlmErrorCode.SERVICE_UNAVAILABLE.exception("COURSES_DOWN"))
        .when(courses).requireCourseTeacher(courseId, ownerCaller);

    assertThatThrownBy(() -> authorization.requireCourseTeacher(courseId, ownerCaller))
        .isInstanceOf(CodedException.class)
        .satisfies(ex -> assertThat(LlmErrorCode.statusOf((CodedException) ex)).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
  }

  @Test
  void requireDraftOwner_authorizedOwnerAndTeacher_returnsDraft() {
    CalibrationDraft draft = createDraft(courseId, ownerId);
    when(drafts.findById(draftId)).thenReturn(Optional.of(draft));

    CalibrationDraft result = authorization.requireDraftOwner(courseId, draftId, ownerCaller);

    assertThat(result).isSameAs(draft);
    verify(courses).requireCourseTeacher(courseId, ownerCaller);
  }

  @Test
  void requireDraftOwner_byDraftIdOnly_authorizedOwnerAndTeacher_returnsDraft() {
    CalibrationDraft draft = createDraft(courseId, ownerId);
    when(drafts.findById(draftId)).thenReturn(Optional.of(draft));

    CalibrationDraft result = authorization.requireDraftOwner(draftId, ownerCaller);

    assertThat(result).isSameAs(draft);
    verify(courses).requireCourseTeacher(courseId, ownerCaller);
  }

  @Test
  void requireDraftOwner_strangerCaller_throwsResourceNotFound() {
    CalibrationDraft draft = createDraft(courseId, ownerId);
    when(drafts.findById(draftId)).thenReturn(Optional.of(draft));

    assertThatThrownBy(() -> authorization.requireDraftOwner(courseId, draftId, strangerCaller))
        .isInstanceOf(ResourceNotFoundException.class)
        .hasMessage("CALIBRATION_RESOURCE_NOT_FOUND");
  }

  @Test
  void requireDraftOwner_draftNotFound_throwsResourceNotFound() {
    when(drafts.findById(draftId)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> authorization.requireDraftOwner(courseId, draftId, ownerCaller))
        .isInstanceOf(ResourceNotFoundException.class)
        .hasMessage("CALIBRATION_RESOURCE_NOT_FOUND");
  }

  @Test
  void requireDraftOwner_differentCourseId_throwsResourceNotFound() {
    UUID otherCourseId = UUID.randomUUID();
    CalibrationDraft draft = createDraft(otherCourseId, ownerId);
    when(drafts.findById(draftId)).thenReturn(Optional.of(draft));

    assertThatThrownBy(() -> authorization.requireDraftOwner(courseId, draftId, ownerCaller))
        .isInstanceOf(ResourceNotFoundException.class)
        .hasMessage("CALIBRATION_RESOURCE_NOT_FOUND");
  }

  @Test
  void requireDraftOwner_whenCoursesThrows503_propagates503() {
    CalibrationDraft draft = createDraft(courseId, ownerId);
    when(drafts.findById(draftId)).thenReturn(Optional.of(draft));
    org.mockito.Mockito.doThrow(LlmErrorCode.SERVICE_UNAVAILABLE.exception("COURSES_DOWN"))
        .when(courses).requireCourseTeacher(courseId, ownerCaller);

    assertThatThrownBy(() -> authorization.requireDraftOwner(courseId, draftId, ownerCaller))
        .isInstanceOf(CodedException.class)
        .satisfies(ex -> assertThat(LlmErrorCode.statusOf((CodedException) ex)).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
  }

  @Test
  void requireDraftOwner_nullActorOrDelegatedUserId_throwsForbidden() {
    CalibrationDraft draft = createDraft(courseId, ownerId);
    when(drafts.findById(draftId)).thenReturn(Optional.of(draft));

    assertThatThrownBy(() -> authorization.requireDraftOwner(courseId, draftId, null))
        .isInstanceOf(CodedException.class)
        .satisfies(ex -> assertThat(LlmErrorCode.statusOf((CodedException) ex)).isEqualTo(HttpStatus.FORBIDDEN))
        .satisfies(ex -> assertThat(((CodedException) ex).code()).isEqualTo("LLM_DELEGATED_IDENTITY_INVALID"));

    CallerIdentity missingUser = new CallerIdentity("gateway", null, "req", "trace");
    assertThatThrownBy(() -> authorization.requireDraftOwner(courseId, draftId, missingUser))
        .isInstanceOf(CodedException.class)
        .satisfies(ex -> assertThat(LlmErrorCode.statusOf((CodedException) ex)).isEqualTo(HttpStatus.FORBIDDEN));
  }

  @Test
  void requireAdmin_whenAdmin_succeeds() {
    when(admins.holdsSkillAdministration(ownerId, ownerCaller)).thenReturn(true);

    authorization.requireSkillAdministration(ownerCaller);
    verify(admins).holdsSkillAdministration(ownerId, ownerCaller);
  }

  @Test
  void requireAdmin_whenNotAdmin_throwsForbidden() {
    when(admins.holdsSkillAdministration(strangerId, strangerCaller)).thenReturn(false);

    assertThatThrownBy(() -> authorization.requireSkillAdministration(strangerCaller))
        .isInstanceOf(CodedException.class)
        .satisfies(ex -> assertThat(LlmErrorCode.statusOf((CodedException) ex)).isEqualTo(HttpStatus.FORBIDDEN));
  }

  @Test
  void requireAdmin_whenAdminsThrows503_propagates503() {
    when(admins.holdsSkillAdministration(ownerId, ownerCaller))
        .thenThrow(LlmErrorCode.SERVICE_UNAVAILABLE.exception("USERS_DOWN"));

    assertThatThrownBy(() -> authorization.requireSkillAdministration(ownerCaller))
        .isInstanceOf(CodedException.class)
        .satisfies(ex -> assertThat(LlmErrorCode.statusOf((CodedException) ex)).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
  }
}

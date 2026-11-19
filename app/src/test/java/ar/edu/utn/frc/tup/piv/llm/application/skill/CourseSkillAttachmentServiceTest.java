package ar.edu.utn.frc.tup.piv.llm.application.skill;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.ActiveEvaluatorSkill;
import ar.edu.utn.frc.tup.piv.llm.application.port.in.SkillManagementUseCase;
import ar.edu.utn.frc.tup.piv.llm.application.port.in.SkillManagementUseCase.Result;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluatorCourseSkillsPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillVersionPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationExpirationService;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillAttachment;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillState;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

/** Lectura y reemplazo del conjunto activo de skills de un curso. */
class CourseSkillAttachmentServiceTest {
  private final SkillVersionPort versions = mock(SkillVersionPort.class);
  private final EvaluatorCourseSkillsPort courseSkills = mock(EvaluatorCourseSkillsPort.class);
  private final SkillManagementUseCase management = mock(SkillManagementUseCase.class);
  private final CalibrationExpirationService expiration = mock(CalibrationExpirationService.class);
  private final CourseSkillAttachmentService service = new CourseSkillAttachmentService(
      versions, courseSkills, management, expiration, SkillContextLimits.DEFAULTS);
  private final UUID course = UUID.randomUUID();

  private Result result(UUID id, SkillState state, String markdown) {
    return new Result(id, UUID.randomUUID(), "key-" + id, "Skill " + id, "d", 1, markdown, "h",
        state, null, false);
  }

  private SkillAttachment attachment(UUID versionId, boolean active, int order) {
    return new SkillAttachment(UUID.randomUUID(), course, null, versionId, active, order,
        Instant.now(), active ? null : Instant.now());
  }

  @Test
  void activeListsOnlyTheActiveCourseVersionsInExecutionOrder() {
    UUID second = UUID.randomUUID();
    UUID first = UUID.randomUUID();
    UUID off = UUID.randomUUID();
    when(versions.findAttachments(course, null)).thenReturn(List.of(
        attachment(second, true, 1), attachment(off, false, 0), attachment(first, true, 0)));
    when(management.content(first)).thenReturn(result(first, SkillState.AVAILABLE, "a"));
    when(management.content(second)).thenReturn(result(second, SkillState.AVAILABLE, "b"));

    assertThat(service.active(course)).extracting(Result::skillVersionId)
        .containsExactly(first, second);
  }

  @Test
  void replaceKeepsTheOrderIgnoresRepeatedIdsAndWarnsWhenTheSetChangedUnderACalibration() {
    UUID one = UUID.randomUUID();
    UUID two = UUID.randomUUID();
    when(management.content(one)).thenReturn(result(one, SkillState.AVAILABLE, "uno"));
    when(management.content(two)).thenReturn(result(two, SkillState.AVAILABLE, "dos"));
    when(versions.findAttachments(course, null)).thenReturn(List.of());
    when(courseSkills.findActiveSkills(course))
        .thenReturn(List.of())
        .thenReturn(List.of(new ActiveEvaluatorSkill("key-" + one, "uno")));
    when(expiration.hasActiveCalibration(course)).thenReturn(true);

    var replaced = service.replace(course, List.of(two, one, two));

    InOrder order = inOrder(courseSkills);
    order.verify(courseSkills).lockCourse(course);
    order.verify(courseSkills).replaceActiveAttachments(course, List.of(two, one));
    assertThat(replaced.recalibrationRequired()).isTrue();
  }

  @Test
  void replaceDoesNotWarnWhenTheSetDidNotChangeOrThereIsNoCalibration() {
    when(versions.findAttachments(course, null)).thenReturn(List.of());
    when(courseSkills.findActiveSkills(course)).thenReturn(List.of());
    when(expiration.hasActiveCalibration(course)).thenReturn(true);

    assertThat(service.replace(course, List.of()).recalibrationRequired()).isFalse();

    verify(courseSkills).replaceActiveAttachments(course, List.of());
    verify(expiration, never()).hasActiveCalibration(any());
  }

  @Test
  void aVersionThatIsNotAvailableCannotBeAddedButAnActiveOneStays() {
    UUID suspended = UUID.randomUUID();
    when(management.content(suspended)).thenReturn(result(suspended, SkillState.SUSPENDED, "x"));
    when(versions.findAttachments(course, null)).thenReturn(List.of());

    assertThatThrownBy(() -> service.replace(course, List.of(suspended)))
        .isInstanceOf(SkillManagementService.SkillSemanticValidationException.class);
    verify(courseSkills, never()).replaceActiveAttachments(any(), any());

    when(versions.findAttachments(course, null)).thenReturn(List.of(attachment(suspended, true, 0)));
    when(courseSkills.findActiveSkills(course)).thenReturn(List.of());

    service.replace(course, List.of(suspended));

    verify(courseSkills).replaceActiveAttachments(course, List.of(suspended));
  }

  @Test
  void theWholeSectionMustFitItsCap() {
    UUID big = UUID.randomUUID();
    UUID other = UUID.randomUUID();
    String text = "x".repeat(SkillContextLimits.DEFAULT_MAX_CHARS_PER_SKILL);
    when(management.content(big)).thenReturn(result(big, SkillState.AVAILABLE, text));
    when(management.content(other)).thenReturn(result(other, SkillState.AVAILABLE, text));
    UUID third = UUID.randomUUID();
    when(management.content(third)).thenReturn(result(third, SkillState.AVAILABLE, text));
    UUID fourth = UUID.randomUUID();
    when(management.content(fourth)).thenReturn(result(fourth, SkillState.AVAILABLE, text));
    when(versions.findAttachments(course, null)).thenReturn(List.of());

    assertThatThrownBy(() -> service.replace(course, List.of(big, other, third, fourth)))
        .isInstanceOf(SkillContextLimitException.class);
    verify(courseSkills, never()).replaceActiveAttachments(any(), any());
  }
}

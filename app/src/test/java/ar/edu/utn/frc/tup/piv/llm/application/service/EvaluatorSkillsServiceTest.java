package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.ActiveEvaluatorSkill;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluatorCourseSkillsPort;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class EvaluatorSkillsServiceTest {

  private static final ActiveEvaluatorSkill QUALITY =
      new ActiveEvaluatorSkill("code_quality", "Revisa nombres.");
  private static final ActiveEvaluatorSkill TESTS =
      new ActiveEvaluatorSkill("test_runner", "Verifica casos.");

  private final UUID courseId = UUID.randomUUID();
  private EvaluatorCourseSkillsPort repository;
  private CalibrationExpirationService expiration;
  private EvaluatorSkillsService service;

  @BeforeEach
  void setUp() {
    repository = mock(EvaluatorCourseSkillsPort.class);
    expiration = mock(CalibrationExpirationService.class);
    service = new EvaluatorSkillsService(repository, expiration);
  }

  @Test
  void changingTheActiveSetWarnsRecalibrationWithoutExpiringTheCalibration() {
    when(repository.findActiveSkills(courseId))
        .thenReturn(List.of(QUALITY, TESTS))
        .thenReturn(List.of(QUALITY));
    when(expiration.hasActiveCalibration(courseId)).thenReturn(true);

    var result = service.replaceCourseSkills(courseId, List.of("code_quality"));

    assertThat(result.changed()).isTrue();
    assertThat(result.recalibrationRequired()).isTrue();
    var order = inOrder(repository, expiration);
    order.verify(repository).updateCourseSkills(courseId, List.of("code_quality"), null);
    order.verify(repository).findActiveSkills(courseId);
    order.verify(expiration).hasActiveCalibration(courseId);
    // Decisión 20d: cambiar una skill solo avisa. Nada expira ni suspende la calibración vigente.
    org.mockito.Mockito.verifyNoMoreInteractions(expiration);
  }

  @Test
  void changingTheSetWithoutAnActiveCalibrationDoesNotRequireRecalibration() {
    when(repository.findActiveSkills(courseId))
        .thenReturn(List.of(QUALITY))
        .thenReturn(List.of(TESTS));

    var result = service.replaceCourseSkills(courseId, List.of("test_runner"));

    assertThat(result.changed()).isTrue();
    assertThat(result.recalibrationRequired()).isFalse();
  }

  @Test
  void locksTheCourseBeforeReadingTheCurrentSet() {
    when(repository.findActiveSkills(courseId)).thenReturn(List.of(QUALITY));

    service.replaceCourseSkills(courseId, List.of("code_quality"));

    var order = inOrder(repository);
    order.verify(repository).lockCourse(courseId);
    order.verify(repository).findActiveSkills(courseId);
    order.verify(repository).updateCourseSkills(courseId, List.of("code_quality"), null);
    order.verify(repository).findActiveSkills(courseId);
  }

  @Test
  void keepingTheSameActiveSetLeavesTheCalibrationAlone() {
    when(repository.findActiveSkills(courseId)).thenReturn(List.of(QUALITY, TESTS));

    var result = service.replaceCourseSkills(courseId, List.of("code_quality", "test_runner"));

    assertThat(result.changed()).isFalse();
    assertThat(result.recalibrationRequired()).isFalse();
    verify(repository).updateCourseSkills(courseId, List.of("code_quality", "test_runner"), null);
    verify(expiration, never()).hasActiveCalibration(courseId);
  }

  @Test
  void aChangedInstructionOfAnActiveSkillCountsAsAChange() {
    var edited = new ActiveEvaluatorSkill("code_quality", "Otra instrucción.");
    when(repository.findActiveSkills(courseId))
        .thenReturn(List.of(QUALITY))
        .thenReturn(List.of(edited));

    when(expiration.hasActiveCalibration(courseId)).thenReturn(true);

    var result = service.replaceCourseSkills(courseId, List.of("code_quality"));

    assertThat(result.changed()).isTrue();
    assertThat(result.recalibrationRequired()).isTrue();
  }
}

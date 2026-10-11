package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.EvaluatorSkillRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.EvaluatorSkillRepository.EvaluatorSkill;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class EvaluatorSkillsServiceTest {

  private static final EvaluatorSkill QUALITY =
      new EvaluatorSkill("code_quality", "Calidad", "d", "STATIC_ANALYSIS", "Revisa nombres.", true);
  private static final EvaluatorSkill TESTS =
      new EvaluatorSkill("test_runner", "Pruebas", "d", "TEST_RUNNER", "Verifica casos.", true);

  private final UUID courseId = UUID.randomUUID();
  private EvaluatorSkillRepository repository;
  private CalibrationExpirationService expiration;
  private EvaluatorSkillsService service;

  @BeforeEach
  void setUp() {
    repository = mock(EvaluatorSkillRepository.class);
    expiration = mock(CalibrationExpirationService.class);
    service = new EvaluatorSkillsService(repository, expiration);
  }

  @Test
  void changingTheActiveSetExpiresTheCalibrationAfterSavingIt() {
    when(repository.findActiveByCourse(courseId))
        .thenReturn(List.of(QUALITY, TESTS))
        .thenReturn(List.of(QUALITY));

    boolean changed = service.replaceCourseSkills(courseId, List.of("code_quality"));

    assertThat(changed).isTrue();
    var order = inOrder(repository, expiration);
    order.verify(repository).updateCourseSkills(courseId, List.of("code_quality"));
    order.verify(expiration).expireBySkills(courseId);
  }

  @Test
  void locksTheCourseBeforeReadingTheCurrentSet() {
    when(repository.findActiveByCourse(courseId)).thenReturn(List.of(QUALITY));

    service.replaceCourseSkills(courseId, List.of("code_quality"));

    var order = inOrder(repository);
    order.verify(repository).lockCourse(courseId);
    order.verify(repository).findActiveByCourse(courseId);
    order.verify(repository).updateCourseSkills(courseId, List.of("code_quality"));
  }

  @Test
  void keepingTheSameActiveSetLeavesTheCalibrationAlone() {
    when(repository.findActiveByCourse(courseId)).thenReturn(List.of(QUALITY, TESTS));

    boolean changed = service.replaceCourseSkills(courseId, List.of("code_quality", "test_runner"));

    assertThat(changed).isFalse();
    verify(repository).updateCourseSkills(courseId, List.of("code_quality", "test_runner"));
    verify(expiration, never()).expireBySkills(courseId);
  }

  @Test
  void aChangedInstructionOfAnActiveSkillCountsAsAChange() {
    var edited =
        new EvaluatorSkill("code_quality", "Calidad", "d", "STATIC_ANALYSIS", "Otra instrucción.", true);
    when(repository.findActiveByCourse(courseId))
        .thenReturn(List.of(QUALITY))
        .thenReturn(List.of(edited));

    boolean changed = service.replaceCourseSkills(courseId, List.of("code_quality"));

    assertThat(changed).isTrue();
    verify(expiration).expireBySkills(courseId);
  }
}

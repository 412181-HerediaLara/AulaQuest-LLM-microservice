package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.EvaluatorSkillRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.EvaluatorSkillRepository.EvaluatorSkill;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.EvaluatorSkillSetVersion;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.EvaluatorSkillSetVersion.Skill;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class CalibrationSkillsVersionsTest {

  private static final EvaluatorSkill QUALITY =
      new EvaluatorSkill("code_quality", "Calidad", "d", "STATIC_ANALYSIS", "Revisa nombres.", true);
  private static final EvaluatorSkill TESTS =
      new EvaluatorSkill("test_runner", "Pruebas", "d", "TEST_RUNNER", "Verifica casos.", true);

  private final UUID runId = UUID.randomUUID();
  private final UUID courseId = UUID.randomUUID();
  private EvaluatorSkillRepository skills;
  private CalibrationSkillsVersions versions;

  @BeforeEach
  void setUp() {
    skills = mock(EvaluatorSkillRepository.class);
    versions = new CalibrationSkillsVersions(skills);
  }

  private static String hashOf(EvaluatorSkill... active) {
    return EvaluatorSkillSetVersion.of(
            Arrays.stream(active)
                .map(s -> new Skill(s.skillKey(), s.systemInstruction()))
                .toList())
        .hash();
  }

  @Test
  void beginRunRecordsTheVersionOfTheActiveSkillsAndReturnsThem() {
    when(skills.findActiveByCourse(courseId)).thenReturn(List.of(QUALITY, TESTS));

    var active = versions.beginRun(runId, courseId);

    assertThat(active).containsExactly(QUALITY, TESTS);
    verify(skills).saveRunSkillsVersion(runId, hashOf(QUALITY, TESTS));
  }

  @Test
  void aRunIsOutdatedWhenTheCourseChangedItsSkills() {
    when(skills.findRunSkillsVersion(runId)).thenReturn(Optional.of(hashOf(QUALITY, TESTS)));
    when(skills.findActiveByCourse(courseId)).thenReturn(List.of(QUALITY));

    assertThat(versions.isOutdated(runId, courseId)).isTrue();
  }

  @Test
  void aRunIsNotOutdatedWhenTheSkillsAreTheSame() {
    when(skills.findRunSkillsVersion(runId)).thenReturn(Optional.of(hashOf(QUALITY, TESTS)));
    when(skills.findActiveByCourse(courseId)).thenReturn(List.of(TESTS, QUALITY));

    assertThat(versions.isOutdated(runId, courseId)).isFalse();
  }

  @Test
  void lockCourseTakesTheLockOfTheCourseSkills() {
    versions.lockCourse(courseId);

    verify(skills).lockCourse(courseId);
  }

  @Test
  void aRunWithoutARecordedVersionIsNeverOutdated() {
    when(skills.findRunSkillsVersion(runId)).thenReturn(Optional.empty());

    assertThat(versions.isOutdated(runId, courseId)).isFalse();
    verify(skills, never()).findActiveByCourse(courseId);
    verify(skills, never()).saveRunSkillsVersion(eq(runId), anyString());
  }
}

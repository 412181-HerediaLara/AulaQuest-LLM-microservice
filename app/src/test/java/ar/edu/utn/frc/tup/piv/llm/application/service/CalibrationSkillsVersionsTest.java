package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationEvaluatorSkill;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationEvaluatorSkillsPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseEvaluatorRulesPort;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.EvaluatorSkillSetVersion;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.EvaluatorSkillSetVersion.Skill;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class CalibrationSkillsVersionsTest {

  private static final CalibrationEvaluatorSkill QUALITY =
      new CalibrationEvaluatorSkill("code_quality", "Calidad", "Revisa nombres.");
  private static final CalibrationEvaluatorSkill TESTS =
      new CalibrationEvaluatorSkill("test_runner", "Pruebas", "Verifica casos.");

  private final UUID runId = UUID.randomUUID();
  private final UUID courseId = UUID.randomUUID();
  private CalibrationEvaluatorSkillsPort skills;
  private CalibrationSkillsVersions versions;

  @BeforeEach
  void setUp() {
    skills = mock(CalibrationEvaluatorSkillsPort.class);
    versions = new CalibrationSkillsVersions(skills);
  }

  private static String hashOf(CalibrationEvaluatorSkill... active) {
    return EvaluatorSkillSetVersion.of(
            Arrays.stream(active)
                .map(s -> new Skill(s.skillKey(), s.systemInstruction()))
                .toList())
        .hash();
  }

  @Test
  void beginRunRecordsTheVersionOfTheActiveSkillsAndReturnsThem() {
    when(skills.findActiveCalibrationSkills(courseId)).thenReturn(List.of(QUALITY, TESTS));

    var active = versions.beginRun(runId, courseId);

    assertThat(active).containsExactly(QUALITY, TESTS);
    verify(skills).saveCalibrationSkillsVersion(runId, hashOf(QUALITY, TESTS));
  }

  @Test
  void aRunIsOutdatedWhenTheCourseChangedItsSkills() {
    when(skills.findCalibrationSkillsVersion(runId)).thenReturn(Optional.of(hashOf(QUALITY, TESTS)));
    when(skills.findActiveCalibrationSkills(courseId)).thenReturn(List.of(QUALITY));

    assertThat(versions.isOutdated(runId, courseId)).isTrue();
  }

  @Test
  void aRunIsNotOutdatedWhenTheSkillsAreTheSame() {
    when(skills.findCalibrationSkillsVersion(runId)).thenReturn(Optional.of(hashOf(QUALITY, TESTS)));
    when(skills.findActiveCalibrationSkills(courseId)).thenReturn(List.of(TESTS, QUALITY));

    assertThat(versions.isOutdated(runId, courseId)).isFalse();
  }

  @Test
  void lockCourseTakesTheLockOfTheCourseSkills() {
    versions.lockCourse(courseId);

    verify(skills).lockCalibrationSkills(courseId);
  }

  @Test
  void aRunWithoutARecordedVersionIsNeverOutdated() {
    when(skills.findCalibrationSkillsVersion(runId)).thenReturn(Optional.empty());

    assertThat(versions.isOutdated(runId, courseId)).isFalse();
    verify(skills, never()).findActiveCalibrationSkills(courseId);
    verify(skills, never()).saveCalibrationSkillsVersion(eq(runId), anyString());
  }

  @Test
  void theGoverningRunIsOutdatedWhenThePortSaysItsSnapshotNoLongerMatches() {
    when(skills.isGoverningSkillsOutdated(courseId, runId)).thenReturn(true);

    assertThat(versions.isGoverningOutdated(runId, courseId)).isTrue();
    verify(skills).isGoverningSkillsOutdated(courseId, runId);
  }

  @Test
  void theGoverningRunIsCurrentWhenThePortSaysItsSnapshotStillMatches() {
    when(skills.isGoverningSkillsOutdated(courseId, runId)).thenReturn(false);

    assertThat(versions.isGoverningOutdated(runId, courseId)).isFalse();
  }
  @Test
  void governingCalibrationWarnsWhenTeacherRulesChanged() {
    var rules = mock(CourseEvaluatorRulesPort.class);
    var withRules = new CalibrationSkillsVersions(skills, rules);
    when(rules.isGoverningOutdated(runId, courseId)).thenReturn(true);
    assertThat(withRules.isGoverningOutdated(runId, courseId)).isTrue();
  }
}

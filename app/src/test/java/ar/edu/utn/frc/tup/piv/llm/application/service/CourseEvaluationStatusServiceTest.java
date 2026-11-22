package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseEvaluationStatusPort;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.ActiveCalibration;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CourseEvaluationStatusServiceTest {

  private final UUID courseId = UUID.randomUUID();
  private final UUID runId = UUID.randomUUID();
  private final ActiveCalibration active = new ActiveCalibration(courseId, runId, OffsetDateTime.now());

  @Test
  void theActiveCalibrationIsOutdatedWhenTheCoursesSkillsNoLongerMatchItsSnapshot() {
    var versions = mock(CalibrationSkillsVersions.class);
    when(versions.isGoverningOutdated(runId, courseId)).thenReturn(true);
    var service = new CourseEvaluationStatusService(mock(CourseEvaluationStatusPort.class));
    service.setSkillsVersions(versions);

    assertThat(service.skillsOutdated(active)).isTrue();
  }

  @Test
  void theActiveCalibrationIsCurrentWhenTheSkillsStillMatch() {
    var versions = mock(CalibrationSkillsVersions.class);
    when(versions.isGoverningOutdated(runId, courseId)).thenReturn(false);
    var service = new CourseEvaluationStatusService(mock(CourseEvaluationStatusPort.class));
    service.setSkillsVersions(versions);

    assertThat(service.skillsOutdated(active)).isFalse();
  }

  @Test
  void withoutTheSkillsDetectorTheCalibrationIsNeverMarkedOutdated() {
    var service = new CourseEvaluationStatusService(mock(CourseEvaluationStatusPort.class));

    assertThat(service.skillsOutdated(active)).isFalse();
  }

  @Test
  void theRulesThatEnteredWithTheCalibrationAreFlaggedWhenThePackageDidNotGetCloserOnNewCases() {
    var repository = mock(CourseEvaluationStatusPort.class);
    when(repository.activeCalibration(courseId)).thenReturn(java.util.Optional.of(active));
    var metrics = mock(ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationMetricsPort.class);
    var rules = mock(ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseEvaluatorRulesPort.class);
    UUID newRule = UUID.randomUUID();
    when(rules.newRuleIds(runId, courseId)).thenReturn(java.util.Set.of(newRule));
    var service = new CourseEvaluationStatusService(repository);
    service.setRuleEffect(metrics, rules);

    for (var verdict : ar.edu.utn.frc.tup.piv.llm.domain.CalibrationEffect.Verdict.values()) {
      when(metrics.findNewCasesEffect(runId)).thenReturn(java.util.Optional.of(effectOf(verdict)));
      assertThat(service.rulesWithoutEffectOnNewCases(courseId))
          .as(verdict.name())
          .isEqualTo(verdict == ar.edu.utn.frc.tup.piv.llm.domain.CalibrationEffect.Verdict.ACERCA
              ? java.util.Set.of() : java.util.Set.of(newRule));
    }
  }

  @Test
  void nothingIsFlaggedWithoutMeasurementWithoutACalibrationOrWithoutTheMemory() {
    var repository = mock(CourseEvaluationStatusPort.class);
    var metrics = mock(ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationMetricsPort.class);
    var rules = mock(ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseEvaluatorRulesPort.class);
    var service = new CourseEvaluationStatusService(repository);

    assertThat(service.rulesWithoutEffectOnNewCases(courseId)).isEmpty();
    service.setRuleEffect(metrics, rules);
    assertThat(service.rulesWithoutEffectOnNewCases(courseId)).isEmpty();
    when(repository.activeCalibration(courseId)).thenReturn(java.util.Optional.of(active));
    when(metrics.findNewCasesEffect(runId)).thenReturn(java.util.Optional.empty());
    assertThat(service.rulesWithoutEffectOnNewCases(courseId)).isEmpty();
  }

  private static ar.edu.utn.frc.tup.piv.llm.domain.CalibrationEffect.Result effectOf(
      ar.edu.utn.frc.tup.piv.llm.domain.CalibrationEffect.Verdict verdict) {
    var zero = new ar.edu.utn.frc.tup.piv.llm.domain.CalibrationEffect.Measurement(java.math.BigDecimal.ONE, null);
    return new ar.edu.utn.frc.tup.piv.llm.domain.CalibrationEffect.Result(zero, zero, java.math.BigDecimal.ZERO,
        verdict);
  }
}

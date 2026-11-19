package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationRepetitionProperties;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationThresholds;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationVerdictProperties;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationMetricsPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationMetricsPort.DimensionError;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationMetric;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.DimensionMetric;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CalibrationMetricsServiceTest {
  private final CalibrationMetricsPort port = mock(CalibrationMetricsPort.class);
  private final UUID course = UUID.randomUUID();
  private final UUID run = UUID.randomUUID();

  @Test
  void showsTheConfiguredDimensionLimitInsteadOfThePersistedOne() {
    var withLimits = new CalibrationMetricsService(port, configuredThresholds(7), new CalibrationRepetitionProperties(3));
    when(port.belongsToCourse(course, run)).thenReturn(true);
    when(port.findDimensionsByRun(run)).thenReturn(List.of(error()));

    assertThat(withLimits.findDimensions(course, run)).singleElement()
        .extracting(DimensionMetric::threshold).isEqualTo(BigDecimal.valueOf(7));
  }

  @Test
  void marksTheCaseUnstableOnlyWhenItsRepetitionsExceedTheConfiguredSpread() {
    when(port.belongsToCourse(course, run)).thenReturn(true);
    when(port.findDimensionsByRun(run)).thenReturn(List.of(error()));

    assertThat(new CalibrationMetricsService(port, configuredThresholds(10), new CalibrationRepetitionProperties(3, 15))
        .findDimensions(course, run)).singleElement().extracting(DimensionMetric::unstable).isEqualTo(true);
    assertThat(new CalibrationMetricsService(port, configuredThresholds(10), new CalibrationRepetitionProperties(3, 40))
        .findDimensions(course, run)).singleElement().extracting(DimensionMetric::unstable).isEqualTo(false);
  }

  @Test
  void theStabilityShownIsTheDecisionOfTheStagedRuleNotAnotherThreshold() {
    // Dos repeticiones que difieren 18: la regla escalonada las da por firmes (coinciden a 20), así que
    // la métrica no puede mostrarlas como inestables con el umbral de duda de 15 de las cinco llamadas.
    when(port.belongsToCourse(course, run)).thenReturn(true);
    when(port.findDimensionsByRun(run)).thenReturn(List.of(new DimensionError(run, UUID.randomUUID(), "AUTONOMY",
        BigDecimal.valueOf(70), BigDecimal.valueOf(69), BigDecimal.valueOf(1),
        List.of(Map.of("AUTONOMY", 60), Map.of("AUTONOMY", 78)), null)));
    var staged = new ar.edu.utn.frc.tup.piv.llm.application.parameter.StagedScoringProperties(2, 5, 10, 20);

    assertThat(new CalibrationMetricsService(port, configuredThresholds(10),
        new CalibrationRepetitionProperties(5, 15), staged).findDimensions(course, run))
        .singleElement().extracting(DimensionMetric::unstable).isEqualTo(false);
    // Sin escalón (modo fijo), la misma regla de siempre: 18 supera 15.
    assertThat(new CalibrationMetricsService(port, configuredThresholds(10),
        new CalibrationRepetitionProperties(5, 15)).findDimensions(course, run))
        .singleElement().extracting(DimensionMetric::unstable).isEqualTo(true);
  }

  @Test
  void theEffectIsOnlyReadForARunOfTheCourse() {
    var service = new CalibrationMetricsService(port, configuredThresholds(10), new CalibrationRepetitionProperties(3));
    var effect = ar.edu.utn.frc.tup.piv.llm.domain.CalibrationEffect.compare(
        new ar.edu.utn.frc.tup.piv.llm.domain.CalibrationEffect.Measurement(BigDecimal.ONE, null),
        new ar.edu.utn.frc.tup.piv.llm.domain.CalibrationEffect.Measurement(BigDecimal.TEN, null));
    when(port.belongsToCourse(course, run)).thenReturn(true);
    when(port.findEffect(run)).thenReturn(java.util.Optional.of(effect));

    assertThat(service.findEffect(course, run)).contains(effect);

    UUID foreign = UUID.randomUUID();
    assertThatThrownBy(() -> service.findEffect(foreign, run)).isInstanceOf(CodedException.class);
  }

  @Test
  void returnsDimensionMetricsOfAnOwnedRun() {
    var service = new CalibrationMetricsService(port, configuredThresholds(10), new CalibrationRepetitionProperties(3));
    when(port.belongsToCourse(course, run)).thenReturn(true);
    when(port.findDimensionsByRun(run)).thenReturn(List.of(error()));

    assertThat(service.findDimensions(course, run)).singleElement()
        .extracting(DimensionMetric::threshold)
        .isEqualTo(BigDecimal.valueOf(10));
  }

  @Test
  void anInstitutionalRunShowsThePlatformLimitWithoutAskingForACourse() {
    var limits = mock(CalibrationThresholds.class);
    when(limits.forInstitutionalRun()).thenReturn(new ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Thresholds(
        BigDecimal.valueOf(5), 10, 9));
    when(port.isPlatformRun(run)).thenReturn(true);
    when(port.findDimensionsByRun(run)).thenReturn(List.of(error()));

    assertThat(new CalibrationMetricsService(port, limits, new CalibrationRepetitionProperties(3)).findPlatformDimensions(run)).singleElement()
        .extracting(DimensionMetric::threshold).isEqualTo(BigDecimal.valueOf(9));
  }

  @Test
  void rejectsDimensionMetricsOfARunFromAnotherCourse() {
    var service = new CalibrationMetricsService(port, configuredThresholds(20), new CalibrationRepetitionProperties(3));
    when(port.belongsToCourse(course, run)).thenReturn(false);

    assertThatThrownBy(() -> service.findDimensions(course, run))
        .isInstanceOfSatisfying(
            CodedException.class,
            e -> {
              assertThat(e.code()).isEqualTo("CALIBRATION_RESOURCE_NOT_FOUND");
              assertThat(e.getMessage()).isEqualTo("Calibration resource not found");
              assertThat(e.params()).containsEntry("runId", run.toString());
            });
  }

  @Test
  void portProvidesNoDimensionsByDefault() {
    CalibrationMetricsPort minimal = new CalibrationMetricsPort() {
      @Override
      public void record(CalibrationMetric metric) { }

      @Override
      public List<CalibrationMetric> findByRun(UUID id) {
        return List.of();
      }

      @Override
      public boolean belongsToCourse(UUID courseId, UUID runId) {
        return true;
      }

      @Override
      public boolean isPlatformRun(UUID runId) {
        return false;
      }
    };

    assertThat(minimal.findDimensionsByRun(run)).isEmpty();
  }

  private DimensionError error() {
    return new DimensionError(run, UUID.randomUUID(), "AUTONOMY", BigDecimal.valueOf(90),
        BigDecimal.valueOf(60), BigDecimal.valueOf(30),
        List.of(Map.of("AUTONOMY", 40), Map.of("AUTONOMY", 80)), null);
  }

  private CalibrationThresholds configuredThresholds(int dimension) {
    return new CalibrationThresholds(
        new CalibrationVerdictProperties(BigDecimal.valueOf(5), 10, dimension));
  }
}

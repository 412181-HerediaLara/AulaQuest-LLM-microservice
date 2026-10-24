package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationMetricsPort;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.DimensionMetric;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CalibrationMetricsServiceTest {
  private final CalibrationMetricsPort port = mock(CalibrationMetricsPort.class);
  private final CalibrationMetricsService service = new CalibrationMetricsService(port);
  private final UUID course = UUID.randomUUID();
  private final UUID run = UUID.randomUUID();

  @Test
  void showsTheCurrentPar14LimitInsteadOfThePersistedOne() throws Exception {
    var par14 = new ar.edu.utn.frc.tup.piv.llm.application.parameter.Par14Thresholds();
    par14.update(new com.fasterxml.jackson.databind.ObjectMapper().readTree("{\"average\":5,\"dimension\":7}"), 1);
    var withPar14 = new CalibrationMetricsService(port, par14);
    var metric = new DimensionMetric(run, UUID.randomUUID(), "AUTONOMY", BigDecimal.valueOf(90),
        BigDecimal.valueOf(60), BigDecimal.valueOf(30), BigDecimal.TEN);
    when(port.belongsToCourse(course, run)).thenReturn(true);
    when(port.findDimensionsByRun(run)).thenReturn(List.of(metric));

    assertThat(withPar14.findDimensions(course, run)).singleElement()
        .extracting(DimensionMetric::threshold).isEqualTo(BigDecimal.valueOf(7));
  }

  @Test
  void returnsDimensionMetricsOfAnOwnedRun() {
    var metric = new DimensionMetric(run, UUID.randomUUID(), "AUTONOMY", BigDecimal.valueOf(90),
        BigDecimal.valueOf(60), BigDecimal.valueOf(30), BigDecimal.TEN);
    when(port.belongsToCourse(course, run)).thenReturn(true);
    when(port.findDimensionsByRun(run)).thenReturn(List.of(metric));

    assertThat(service.findDimensions(course, run)).containsExactly(metric);
  }

  @Test
  void rejectsDimensionMetricsOfARunFromAnotherCourse() {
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
      public void record(ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationMetric metric) { }

      @Override
      public List<ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationMetric> findByRun(UUID id) {
        return List.of();
      }

      @Override
      public boolean belongsToCourse(UUID courseId, UUID runId) {
        return true;
      }
    };

    assertThat(minimal.findDimensionsByRun(run)).isEmpty();
  }
}

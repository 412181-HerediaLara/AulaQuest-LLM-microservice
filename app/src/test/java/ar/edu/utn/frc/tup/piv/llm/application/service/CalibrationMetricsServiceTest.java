package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.Par14Thresholds;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationMetricsPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationMetricsPort.DimensionError;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseOrganizationQueryPort;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationMetric;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.DimensionMetric;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CalibrationMetricsServiceTest {
  private final CalibrationMetricsPort port = mock(CalibrationMetricsPort.class);
  private final UUID course = UUID.randomUUID();
  private final UUID run = UUID.randomUUID();
  private final UUID organization = UUID.randomUUID();
  private final CourseOrganizationQueryPort owners = mock(CourseOrganizationQueryPort.class);

  @Test
  void showsTheCurrentPar14LimitInsteadOfThePersistedOne() throws Exception {
    var par14 = configuredPar14(7);
    var withPar14 = new CalibrationMetricsService(port, par14);
    when(port.belongsToCourse(course, run)).thenReturn(true);
    when(port.findDimensionsByRun(run)).thenReturn(List.of(error()));

    assertThat(withPar14.findDimensions(course, run)).singleElement()
        .extracting(DimensionMetric::threshold).isEqualTo(BigDecimal.valueOf(7));
  }

  @Test
  void returnsDimensionMetricsOfAnOwnedRun() throws Exception {
    var service = new CalibrationMetricsService(port, configuredPar14(10));
    when(port.belongsToCourse(course, run)).thenReturn(true);
    when(port.findDimensionsByRun(run)).thenReturn(List.of(error()));

    assertThat(service.findDimensions(course, run)).singleElement()
        .extracting(DimensionMetric::threshold)
        .isEqualTo(BigDecimal.valueOf(10));
  }

  @Test
  void anInstitutionalRunShowsThePlatformLimitWithoutAskingForACourse() {
    var limits = mock(Par14Thresholds.class);
    when(limits.forInstitutionalRun()).thenReturn(new ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Thresholds(
        BigDecimal.valueOf(5), 9));
    when(port.isPlatformRun(run)).thenReturn(true);
    when(port.findDimensionsByRun(run)).thenReturn(List.of(error()));

    assertThat(new CalibrationMetricsService(port, limits).findPlatformDimensions(run)).singleElement()
        .extracting(DimensionMetric::threshold).isEqualTo(BigDecimal.valueOf(9));
  }

  @Test
  void rejectsDimensionMetricsOfARunFromAnotherCourse() {
    var service = new CalibrationMetricsService(port, new Par14Thresholds());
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
        BigDecimal.valueOf(60), BigDecimal.valueOf(30));
  }

  private Par14Thresholds configuredPar14(int dimension) throws Exception {
    when(owners.find(course)).thenReturn(Optional.of(organization));
    var thresholds = new Par14Thresholds(null, owners);
    thresholds.update(organization,
        new ObjectMapper().readTree("{\"average\":5,\"dimension\":" + dimension + "}"), 1L);
    return thresholds;
  }
}

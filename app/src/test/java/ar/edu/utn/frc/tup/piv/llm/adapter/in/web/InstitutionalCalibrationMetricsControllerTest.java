package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationMetricsService;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationMetric;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.DimensionMetric;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Métricas caso por caso de una corrida institucional. */
class InstitutionalCalibrationMetricsControllerTest {
  private static final UUID RUN = UUID.randomUUID();
  private static final UUID CASE = UUID.randomUUID();

  private final CalibrationMetricsService metrics = mock(CalibrationMetricsService.class);
  private final GoldenSetAuthorization authorization = mock(GoldenSetAuthorization.class);
  private final InstitutionalCalibrationMetricsController controller =
      new InstitutionalCalibrationMetricsController(metrics, authorization);

  @Test
  void returnsTheDimensionAndSubcriterionItemsOfAnInstitutionalRun() {
    UUID subcriterion = UUID.randomUUID();
    when(metrics.findPlatform(RUN)).thenReturn(List.of(new CalibrationMetric(RUN, CASE, subcriterion,
        new BigDecimal("80"), new BigDecimal("75"), new BigDecimal("5"), new BigDecimal("10"))));
    when(metrics.findPlatformDimensions(RUN)).thenReturn(List.of(new DimensionMetric(RUN, CASE, "autonomy",
        new BigDecimal("80"), new BigDecimal("70"), new BigDecimal("10"), new BigDecimal("8"), true, null)));

    var response = controller.metrics(RUN);

    verify(authorization).requireInstitutionalReader();
    assertThat(response.runId()).isEqualTo(RUN);
    assertThat(response.metrics()).hasSize(2);
    assertThat(response.metrics().get(0).subcriterionId()).isEqualTo(subcriterion);
    assertThat(response.metrics().get(0).dimension()).isNull();
    assertThat(response.metrics().get(1).dimension()).isEqualTo("autonomy");
    assertThat(response.metrics().get(1).threshold()).isEqualByComparingTo("8");
  }

  @Test
  void aRunThatIsNotInstitutionalPropagatesTheNotFound() {
    when(metrics.findPlatform(RUN)).thenThrow(new CodedException("CALIBRATION_RESOURCE_NOT_FOUND", "no"));

    assertThatThrownBy(() -> controller.metrics(RUN)).isInstanceOf(CodedException.class);
  }
}

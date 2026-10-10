package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.ConsumptionTotals;
import ar.edu.utn.frc.tup.piv.llm.application.model.DomainConsumption;
import ar.edu.utn.frc.tup.piv.llm.application.model.LatencyPercentiles;
import ar.edu.utn.frc.tup.piv.llm.application.model.ModelConsumption;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiConsumptionQueryPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.ConsumptionFilter;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.UnknownConsumptionDomainException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

class AiConsumptionServiceTest {

  private static final ConsumptionFilter FILTER =
      new ConsumptionFilter(LocalDate.of(2026, 10, 1), LocalDate.of(2026, 10, 10), false);

  private final AiConsumptionQueryPort queries = mock(AiConsumptionQueryPort.class);
  private final AiConsumptionService service = new AiConsumptionService(queries);

  private static DomainConsumption domain(String name, String cost) {
    return new DomainConsumption(name, new ConsumptionTotals(2, 10, 5, new BigDecimal(cost)), 1, 100);
  }

  @Test
  void domainsAreTheQueryResultWithoutReordering() {
    var expected = List.of(domain("evaluator", "3"), domain("tutor", "2"));
    when(queries.byDomain(FILTER)).thenReturn(expected);

    assertThat(service.domains(FILTER)).isEqualTo(expected);
  }

  @Test
  void theDetailJoinsTheDomainItsLatencyAndItsModels() {
    var models =
        List.of(
            new ModelConsumption(
                "acme", "m1", new ConsumptionTotals(2, 10, 5, BigDecimal.ONE), 0, 50));
    when(queries.byDomain(FILTER)).thenReturn(List.of(domain("evaluator", "3"), domain("tutor", "2")));
    when(queries.latency(FILTER, AiCallDomain.TUTOR)).thenReturn(new LatencyPercentiles(250, 385));
    when(queries.byModel(FILTER, AiCallDomain.TUTOR)).thenReturn(models);

    var detail = service.domain(FILTER, "TUTOR");

    assertThat(detail.domain().domain()).isEqualTo("tutor");
    assertThat(detail.domain().totals().costUsd()).isEqualByComparingTo("2");
    assertThat(detail.latency()).isEqualTo(new LatencyPercentiles(250, 385));
    assertThat(detail.models()).isEqualTo(models);
  }

  @Test
  void aKnownDomainWithoutCallsInTheRangeHasZerosInsteadOfFailing() {
    when(queries.byDomain(FILTER)).thenReturn(List.of(domain("tutor", "2")));
    when(queries.latency(any(), any())).thenReturn(new LatencyPercentiles(0, 0));
    when(queries.byModel(any(), any())).thenReturn(List.of());

    var detail = service.domain(FILTER, "rag");

    assertThat(detail.domain().domain()).isEqualTo("rag");
    assertThat(detail.domain().totals().calls()).isZero();
    assertThat(detail.domain().totals().costUsd()).isEqualByComparingTo(BigDecimal.ZERO);
    assertThat(detail.models()).isEmpty();
  }

  @Test
  void aDomainOutsideTheClosedListIsUnknownAndNothingIsQueried() {
    assertThatThrownBy(() -> service.domain(FILTER, "crypto_mining"))
        .isInstanceOf(UnknownConsumptionDomainException.class)
        .hasMessageContaining("crypto_mining");

    verify(queries, org.mockito.Mockito.never()).byModel(any(), any());
  }
}

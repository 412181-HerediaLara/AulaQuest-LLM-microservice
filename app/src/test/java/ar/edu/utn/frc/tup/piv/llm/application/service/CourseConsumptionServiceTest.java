package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.ConsumptionTotals;
import ar.edu.utn.frc.tup.piv.llm.application.model.PeriodConsumption;
import ar.edu.utn.frc.tup.piv.llm.application.model.ProviderConsumption;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseConsumptionQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.UserConsumptionAuditPort;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.ConsumptionFilter;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.CourseConsumptionQuery;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.Granularity;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

class CourseConsumptionServiceTest {
  private final CourseConsumptionQueryPort queries = mock(CourseConsumptionQueryPort.class);
  private final UserConsumptionAuditPort audit = mock(UserConsumptionAuditPort.class);
  private final Clock clock = Clock.fixed(Instant.parse("2026-10-02T12:00:00Z"), ZoneOffset.UTC);
  private final CourseConsumptionService service = new CourseConsumptionService(queries, audit, new ObjectMapper(), clock);
  private final CallerIdentity actor = new CallerIdentity("synthetic", UUID.randomUUID(), "request", "trace");
  private final CourseConsumptionQuery query = new CourseConsumptionQuery(UUID.randomUUID(),
      new ConsumptionFilter(LocalDate.of(2026, 10, 1), LocalDate.of(2026, 10, 3), false), null, null);

  @Test
  void auditFailurePreventsEveryDatabaseRead() {
    doThrow(new DataAccessResourceFailureException("synthetic")).when(audit)
        .record(anyString(), anyString(), any(), any(), anyString());
    assertThatThrownBy(() -> service.summary(query, actor)).isInstanceOf(DataAccessResourceFailureException.class);
    assertThatThrownBy(() -> service.domains(query, actor)).isInstanceOf(DataAccessResourceFailureException.class);
    assertThatThrownBy(() -> service.timeseries(query, Granularity.DAY, actor)).isInstanceOf(DataAccessResourceFailureException.class);
    verifyNoInteractions(queries);
  }

  @Test
  void periodsWithoutRowsAreEmptyAndCurrentOrFuturePeriodsRemainPartial() {
    var total = new ConsumptionTotals(1, 3, 5, new BigDecimal("0.00000001"));
    when(queries.timeseries(query, Granularity.DAY)).thenReturn(List.of(
        new PeriodConsumption(LocalDate.of(2026, 10, 2), total)));
    var points = service.timeseries(query, Granularity.DAY, actor);
    assertThat(points).hasSize(3);
    assertThat(points.get(0).totals().calls()).isZero();
    assertThat(points.get(0).partial()).isFalse();
    assertThat(points.get(1).totals()).isEqualTo(total);
    assertThat(points.get(1).partial()).isTrue();
    assertThat(points.get(2).partial()).isTrue();
  }

  @Test
  void summaryAndProviderBreakdownShareOneSnapshotWithoutRoundingIndividualCosts() {
    when(queries.byProvider(query)).thenReturn(List.of(
        new ProviderConsumption("fake", new ConsumptionTotals(2, 20, 3, new BigDecimal("0.00000001"))),
        new ProviderConsumption("other", new ConsumptionTotals(1, 4, 5, new BigDecimal("0.00000002")))));
    var summary = service.summary(query, actor);
    assertThat(summary.totals()).isEqualTo(new ConsumptionTotals(3, 24, 8, new BigDecimal("0.00000003")));
    assertThat(summary.providers()).hasSize(2);
    assertThatThrownBy(() -> summary.providers().clear()).isInstanceOf(UnsupportedOperationException.class);
    assertThat(summary.personalKeys().calls()).isZero();
  }

  // Decisión del 2026-10-21: lo gastado con keys personales no es de la plataforma; va aparte.
  @Test
  void personalKeySpendingIsReportedApartFromThePlatformTotals() {
    when(queries.byProvider(query)).thenReturn(List.of(
        new ProviderConsumption("fake", new ConsumptionTotals(2, 20, 3, new BigDecimal("0.10")))));
    var personal = new ConsumptionTotals(4, 40, 6, new BigDecimal("0.30"));
    when(queries.personalKeys(query)).thenReturn(personal);

    var summary = service.summary(query, actor);

    assertThat(summary.totals().costUsd()).isEqualByComparingTo("0.10");
    assertThat(summary.personalKeys()).isEqualTo(personal);
  }
}

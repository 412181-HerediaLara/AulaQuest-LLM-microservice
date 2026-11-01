package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.model.PeriodConsumption;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiConsumptionQueryPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.ConsumptionFilter;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.Granularity;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.TimeseriesQuery;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Etapa 3 (3.4): agrupacion por dia, semana y mes en UTC, con Postgres real. */
@DisplayName("Evolucion del consumo sobre ai_call_log")
class AiTimeseriesRepositoryIT extends AbstractIntegrationIT {

  private static final UUID COURSE = UUID.fromString("c0a80101-0000-4000-8000-000000000001");
  private static final UUID COURSE_NO_AI = UUID.fromString("c0a80101-0000-4000-8000-000000000003");

  @Autowired AiConsumptionQueryPort consumption;

  @BeforeEach
  void seed() {
    jdbc.update("delete from llm.ai_call_log");
    // Los cursos pertenecen a la organización de test antes de los inserts: el trigger de
    // organización de ai_call_log copia el dueño registrado, y el reporte filtra por organización.
    ownCourse(COURSE);
    ownCourse(COURSE_NO_AI);
    row("tutor", COURSE, true, "2026-08-31T23:59:59Z", "1.00000000");
    row("tutor", COURSE, true, "2026-09-01T00:00:00Z", "2.00000000");
    // Domingo y lunes: el limite entre dos semanas ISO.
    row("evaluator", COURSE, true, "2026-09-06T23:59:59Z", "0.50000000");
    row("evaluator", COURSE, true, "2026-09-07T00:00:00Z", "0.25000000");
    row("tutor", COURSE, true, "2026-10-05T12:00:00Z", "3.00000000");
    row("rag", COURSE_NO_AI, false, "2026-10-05T12:00:00Z", "4.00000000");
  }

  private void row(String domain, UUID course, boolean aiEnabled, String at, String cost) {
    jdbc.update(
        "insert into llm.ai_call_log (occurred_at, function_key, provider, model, domain,"
            + " course_cohort_id, course_ai_enabled, input_tokens, output_tokens, cost_usd,"
            + " latency_ms, outcome, attempts) values (?, 'TUTOR', 'acme', 'm1', ?, ?, ?, 10, 5, ?, 1, 'OK', 1)",
        Timestamp.from(Instant.parse(at)),
        domain,
        course,
        aiEnabled,
        new BigDecimal(cost));
  }

  private static TimeseriesQuery query(
      String from, String to, boolean includeNonAi, Granularity granularity, AiCallDomain domain) {
    return new TimeseriesQuery(
        new ConsumptionFilter(LocalDate.parse(from), LocalDate.parse(to), includeNonAi), granularity, domain);
  }

  @Test
  @DisplayName("Escenario 1: por mes, un punto por mes con consumo, y el limite de mes es UTC")
  void monthlyBucketsSplitAtMidnightUtc() {
    var points = consumption.timeseries(query("2026-08-01", "2026-10-10", false, Granularity.MONTH, null));

    assertThat(points).extracting(PeriodConsumption::periodStart)
        .containsExactly(LocalDate.of(2026, 8, 1), LocalDate.of(2026, 9, 1), LocalDate.of(2026, 10, 1));
    assertThat(points.get(0).totals().costUsd()).isEqualByComparingTo("1");
    assertThat(points.get(0).totals().calls()).isEqualTo(1);
    assertThat(points.get(1).totals().costUsd()).isEqualByComparingTo("2.75");
    assertThat(points.get(1).totals().calls()).isEqualTo(3);
    assertThat(points.get(2).totals().costUsd()).isEqualByComparingTo("3");
  }

  @Test
  @DisplayName("CA2: por semana ISO, empezando el lunes; el domingo 23:59:59 y el lunes 00:00 quedan en semanas distintas")
  void weeklyBucketsStartOnMondayInUtc() {
    var points = consumption.timeseries(query("2026-09-01", "2026-09-13", false, Granularity.WEEK, null));

    assertThat(points).extracting(PeriodConsumption::periodStart)
        .containsExactly(LocalDate.of(2026, 8, 31), LocalDate.of(2026, 9, 7));
    assertThat(points.get(0).totals().costUsd()).isEqualByComparingTo("2.5");
    assertThat(points.get(1).totals().costUsd()).isEqualByComparingTo("0.25");
  }

  @Test
  @DisplayName("Por dia: un punto por dia con consumo")
  void dailyBuckets() {
    var points = consumption.timeseries(query("2026-09-06", "2026-09-07", false, Granularity.DAY, null));

    assertThat(points).extracting(PeriodConsumption::periodStart)
        .containsExactly(LocalDate.of(2026, 9, 6), LocalDate.of(2026, 9, 7));
    assertThat(points.get(0).totals().costUsd()).isEqualByComparingTo("0.5");
  }

  @Test
  @DisplayName("CA1: se puede acotar a un dominio")
  void aSeriesCanBeNarrowedToOneDomain() {
    var points =
        consumption.timeseries(query("2026-08-01", "2026-10-10", false, Granularity.MONTH, AiCallDomain.TUTOR));

    assertThat(points).extracting(p -> p.totals().costUsd().toPlainString())
        .containsExactly("1.00000000", "2.00000000", "3.00000000");
    assertThat(consumption.timeseries(query("2026-08-01", "2026-10-10", false, Granularity.MONTH, AiCallDomain.GENERATOR)))
        .isEmpty();
  }

  @Test
  @DisplayName("CA6: respeta include_non_ai")
  void theSeriesLeavesOutCoursesWithoutAiUnlessAsked() {
    var without = consumption.timeseries(query("2026-10-01", "2026-10-10", false, Granularity.MONTH, null));
    var with = consumption.timeseries(query("2026-10-01", "2026-10-10", true, Granularity.MONTH, null));

    assertThat(without.get(0).totals().costUsd()).isEqualByComparingTo("3");
    assertThat(with.get(0).totals().costUsd()).isEqualByComparingTo("7");
  }

  @Test
  @DisplayName("La suma de los puntos coincide con el total del mismo rango, al decimal exacto")
  void thePointsAddUpToTheTotalOfTheRange() {
    for (Granularity granularity : Granularity.values()) {
      var query = query("2026-08-01", "2026-10-10", true, granularity, null);
      BigDecimal sum =
          consumption.timeseries(query).stream()
              .map(p -> p.totals().costUsd())
              .reduce(BigDecimal.ZERO, BigDecimal::add);

      assertThat(sum).isEqualByComparingTo(consumption.totals(query.filter()).costUsd());
    }
  }
}

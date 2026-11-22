package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.model.ConsumptionTotals;
import ar.edu.utn.frc.tup.piv.llm.application.model.UserConsumption;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiConsumptionQueryPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.ConsumptionFilter;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.ConsumptionRole;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.Granularity;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.TimeseriesQuery;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.UserQuery;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Todas las vistas agregadas deben aplicar el mismo dueño histórico verificable. */
class HistoricalConsumptionIsolationIT extends AbstractIntegrationIT {
  private static final LocalDate DAY = LocalDate.of(2032, 4, 12);
  private static final Instant START = DAY.atStartOfDay(ZoneOffset.UTC).toInstant();
  private static final Instant AT = START.plusSeconds(3600);
  private final UUID a = UUID.randomUUID();
  private final UUID b = UUID.randomUUID();
  private final UUID courseA = UUID.randomUUID();
  private final UUID courseB = UUID.randomUUID();
  private final UUID student = UUID.randomUUID();
  private final String model = "fixture-historical-" + UUID.randomUUID();
  @Autowired private AiConsumptionQueryPort reports;

  @BeforeEach
  void unownedCourses() {
    // El dueño de cada curso lo confirma el test, no el registro automático del fixture.
    withoutAutoCourseOwnership("ai_call_log");
  }

  @AfterEach
  void cleanup() {
    jdbc.update("delete from llm.ai_call_log where model = ?", model);
    jdbc.update("delete from llm.course_organizations where course_id in (?, ?)", courseA, courseB);
  }

  @Test
  void theSameHistoricalRowAppearsInAllAggregatedViewsOnlyAfterOwnershipIsConfirmed() {
    insert(null, courseA, student, AT, true, "0.42", 200);
    insert(null, courseB, student, AT, true, "0.99", 900);

    in(a, () -> assertViews(0, "0", 0));
    confirm(courseA, a);
    confirm(courseB, b);

    in(a, () -> {
      assertViews(1, "0.42", 200);
      assertThat(userRows(userQuery(courseA, false))).singleElement()
          .satisfies(row -> assertUser(row, "0.42", 1));
      assertThat(userRows(userQuery(courseB, false))).isEmpty();
    });
    in(b, () -> {
      assertViews(1, "0.99", 900);
      assertThat(userRows(userQuery(courseB, false))).singleElement()
          .satisfies(row -> assertUser(row, "0.99", 1));
      assertThat(userRows(userQuery(courseA, false))).isEmpty();
    });
    assertThat(jdbc.queryForObject("select count(*) from llm.ai_call_log where model=? and organization_id is null",
        Long.class, model)).isEqualTo(2);
  }

  @Test
  void explicitOrganizationOnAStoredCallTakesPrecedenceOverTheCohortFallback() {
    confirm(courseA, a);
    insert(b, courseA, student, AT, true, "0.25", 11);
    insert(null, courseA, student, AT, true, "0.50", 22);

    in(a, () -> {
      assertViews(1, "0.50", 22);
      assertThat(userRows(userQuery(courseA, false))).singleElement()
          .satisfies(row -> assertUser(row, "0.50", 1));
    });
    in(b, () -> {
      assertViews(1, "0.25", 11);
      assertThat(userRows(userQuery(courseA, false))).singleElement()
          .satisfies(row -> assertUser(row, "0.25", 1));
    });
  }

  @Test
  void includingNonAiAddsOnlyRowsFromTheSameOrganization() {
    confirm(courseA, a);
    confirm(courseB, b);
    insert(null, courseA, student, AT, true, "0.10", 11);
    insert(null, courseA, student, AT, false, "0.20", 22);
    insert(null, courseB, student, AT, false, "0.90", 99);

    in(a, () -> {
      assertTotals(reports.totals(filter(false)), 1, "0.10");
      assertTotals(reports.totals(filter(true)), 2, "0.30");
      assertThat(userRows(userQuery(courseA, false))).singleElement()
          .satisfies(row -> assertUser(row, "0.10", 1));
      assertThat(userRows(userQuery(courseA, true))).singleElement()
          .satisfies(row -> assertUser(row, "0.30", 2));
    });
    in(b, () -> {
      assertTotals(reports.totals(filter(false)), 0, "0");
      assertTotals(reports.totals(filter(true)), 1, "0.90");
    });
  }

  @Test
  void recoveringOwnershipDoesNotChangeTheUtcWindowOfTheOriginalCall() {
    confirm(courseA, a);
    insert(null, courseA, student, START.minusSeconds(1), true, "0.90", 100);
    insert(null, courseA, student, START, true, "0.20", 20);
    insert(null, courseA, student, START.plusSeconds(86399), true, "0.30", 20);
    insert(null, courseA, student, START.plusSeconds(86400), true, "0.95", 100);

    in(a, () -> assertViews(2, "0.50", 20));
  }

  @Test
  void aCourselessCallRequiresExplicitOwnershipAndDoesNotBecomeStudentUsage() {
    insert(null, null, student, AT, true, "0.80", 80);
    insert(a, null, student, AT, true, "0.20", 20);

    in(a, () -> {
      assertViews(1, "0.20", 20);
      assertThat(userRows(userQuery(null, true))).isEmpty();
    });
    in(b, () -> assertViews(0, "0", 0));
  }

  private List<UserConsumption> userRows(UserQuery query) {
    return reports.userPage(query, Map.of(courseA, List.of(student), courseB, List.of(student)), Map.of()).items();
  }

  private void assertViews(long calls, String cost, long p50) {
    var filter = filter(false);
    assertTotals(reports.totals(filter), calls, cost);
    assertThat(reports.latency(filter, AiCallDomain.TUTOR).p50Ms()).isEqualTo(p50);
    var domains = reports.byDomain(filter);
    var models = reports.byModel(filter, AiCallDomain.TUTOR);
    var series = reports.timeseries(new TimeseriesQuery(filter, Granularity.DAY, AiCallDomain.TUTOR));
    if (calls == 0) {
      assertThat(domains).isEmpty();
      assertThat(models).isEmpty();
      assertThat(series).isEmpty();
    } else {
      assertThat(domains).singleElement().satisfies(row -> assertTotals(row.totals(), calls, cost));
      assertThat(models).singleElement().satisfies(row -> assertTotals(row.totals(), calls, cost));
      assertThat(series).singleElement().satisfies(row -> {
        assertThat(row.periodStart()).isEqualTo(DAY);
        assertTotals(row.totals(), calls, cost);
      });
    }
  }

  private void assertTotals(ConsumptionTotals totals, long calls, String cost) {
    assertThat(totals.calls()).isEqualTo(calls);
    assertThat(totals.costUsd()).isEqualByComparingTo(cost);
  }

  private void assertUser(UserConsumption row, String cost, long calls) {
    assertThat(row.userId()).isEqualTo(student);
    assertThat(row.calls()).isEqualTo(calls);
    assertThat(row.consumedUsd()).isEqualByComparingTo(cost);
  }

  private ConsumptionFilter filter(boolean includeNonAi) {
    return new ConsumptionFilter(DAY, DAY, includeNonAi);
  }

  private UserQuery userQuery(UUID course, boolean includeNonAi) {
    return new UserQuery(ConsumptionRole.STUDENT, course, includeNonAi, 0, 100);
  }

  private void confirm(UUID course, UUID organization) {
    jdbc.update("insert into llm.course_organizations (course_id, organization_id) values (?, ?)",
        course, organization);
  }

  private void insert(UUID organization, UUID course, UUID learner, Instant at,
      boolean aiEnabled, String cost, long latency) {
    jdbc.update("""
        insert into llm.ai_call_log
          (organization_id, course_cohort_id, user_id, occurred_at, course_ai_enabled,
           function_key, provider, model, domain, input_tokens, output_tokens, cost_usd,
           latency_ms, outcome, attempts)
        values (?, ?, ?, ?, ?, 'TUTOR', 'fake', ?, 'tutor', 1, 2, ?, ?, 'OK', 1)
        """, organization, course, learner, Timestamp.from(at), aiEnabled, model, new BigDecimal(cost), latency);
  }

  private void in(UUID organization, Runnable body) {
    try (var binding = organizationScope.bindOrganization(organization)) {
      body.run();
    }
  }
}

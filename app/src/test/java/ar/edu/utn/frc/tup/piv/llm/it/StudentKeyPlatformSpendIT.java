package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.CourseBudgetEntry;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiConsumptionQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseAiModePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseBudgetPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseBudgetGate;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.ConsumptionFilter;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.ConsumptionRole;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.Granularity;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.TimeseriesQuery;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.UserQuery;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

/** Con $1 GLOBAL, $2 COURSE, $4 STUDENT, $8 USER y $16 sin alcance en un curso, el dinero de
 * plataforma es 1 + 2 + 16 = 19: la bolsa, la compuerta y los reportes no cuentan STUDENT ni USER,
 * y el alcance nulo sigue contando como plataforma. */
@Transactional
class StudentKeyPlatformSpendIT extends AbstractIntegrationIT {
  private static final String PROVIDER = "byok-platform-spend";
  private static final Instant DAY = Instant.parse("2026-10-02T12:00:00Z");
  private static final ConsumptionFilter PERIOD =
      new ConsumptionFilter(LocalDate.parse("2026-10-01"), LocalDate.parse("2026-10-03"), false);

  @Autowired private AiConsumptionQueryPort consumption;

  private final UUID course = UUID.randomUUID();
  private final UUID user = UUID.randomUUID();

  @BeforeEach
  void seed() {
    ownCourse(course);
    purgeCallLog(null);
    call("GLOBAL", "1.00");
    call("COURSE", "2.00");
    call("STUDENT", "4.00");
    call("USER", "8.00");
    call(null, "16.00");
  }

  private void call(String scope, String cost) {
    jdbc.update("insert into llm.ai_call_log (occurred_at, organization_id, function_key, provider, model, domain,"
        + " course_cohort_id, user_id, course_ai_enabled, input_tokens, output_tokens, cost_usd, latency_ms, outcome,"
        + " attempts, credential_id, credential_scope) values (?, ?, 'TUTOR', ?, 'm1', 'tutor', ?, ?, true, 10, 10, ?,"
        + " 1, 'OK', 1, ?, ?::llm.provider_credential_scope)",
        Timestamp.from(DAY), TestOrganization.ID, PROVIDER, course, user, new BigDecimal(cost), UUID.randomUUID(),
        scope);
  }

  @Test
  void theCoursePoolCountsOnlyPlatformMoney() {
    assertThat(consumption.consumedInCourse(course, true)).isEqualByComparingTo("19.00");
    assertThat(consumption.consumedByUser(course, true)).containsOnlyKeys(user)
        .extractingByKey(user).satisfies(total -> assertThat(total).isEqualByComparingTo("19.00"));
  }

  @Test
  void theBudgetGateTripsOnPlatformMoneyOnly() {
    var modes = mock(CourseAiModePort.class);
    var budgets = mock(CourseBudgetPort.class);
    when(modes.modeOf(course)).thenReturn(CourseAiMode.AI_ENABLED);
    when(budgets.latestBudget(course)).thenReturn(Optional.of(entry("19.00")));

    assertThat(new CourseBudgetGate(modes, budgets, consumption, true).exhausted(course)).isTrue();

    when(budgets.latestBudget(course)).thenReturn(Optional.of(entry("19.01")));
    assertThat(new CourseBudgetGate(modes, budgets, consumption, true).exhausted(course))
        .as("29.01 with every scope would be over; platform money alone is 19").isFalse();
  }

  private CourseBudgetEntry entry(String total) {
    return new CourseBudgetEntry(UUID.randomUUID(), course, 1, new BigDecimal(total), UUID.randomUUID(), DAY);
  }

  @Test
  void theUserAndOrganizationReportsLeaveOutStudentAndUserKeys() {
    var users = consumption.userPage(new UserQuery(ConsumptionRole.STUDENT, course, false, 0, 10),
        Map.of(course, List.of(user)), Map.of()).items();

    assertThat(users).singleElement().satisfies(item -> {
      assertThat(item.calls()).isEqualTo(3);
      assertThat(item.consumedUsd()).isEqualByComparingTo("19.00");
    });
    assertThat(consumption.totals(PERIOD)).satisfies(totals -> {
      assertThat(totals.calls()).isEqualTo(3);
      assertThat(totals.costUsd()).isEqualByComparingTo("19.00");
    });
    assertThat(consumption.byDomain(PERIOD)).singleElement()
        .satisfies(domain -> assertThat(domain.totals().costUsd()).isEqualByComparingTo("19.00"));
    assertThat(consumption.timeseries(new TimeseriesQuery(PERIOD, Granularity.DAY, null))).singleElement()
        .satisfies(point -> assertThat(point.totals().costUsd()).isEqualByComparingTo("19.00"));
    assertThat(consumption.consumedByProvider(true)).singleElement()
        .satisfies(provider -> assertThat(provider.costUsd()).isEqualByComparingTo("19.00"));
  }

  @Test
  void thePhysicalCredentialViewKeepsEveryCallWithItsScope() {
    var all = jdbc.queryForObject("select count(*) from llm.ai_call_log where provider = ?", Integer.class,
        PROVIDER);
    var spent = consumption.spentInPeriod(PERIOD, jdbc.queryForList(
        "select credential_id from llm.ai_call_log where credential_id is not null", UUID.class));

    assertThat(all).isEqualTo(5);
    assertThat(spent.byCredential().values().stream().map(BigDecimal::doubleValue).reduce(0.0, Double::sum))
        .isEqualTo(31.0);
  }
}

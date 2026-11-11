package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.consumption.CreditCallQuery;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.CreditHistoryQuery;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.Granularity;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.InvalidConsumptionParameterException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.AfterEach;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/** Los filtros y vistas públicas no eligen identidad, columnas SQL ni una consulta ilimitada. */
class CreditRequestParametersTest {
  private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-10-23T14:00:00Z"), ZoneOffset.UTC);
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID STUDENT = UUID.randomUUID();

  @AfterEach
  void clearRequest() {
    RequestContextHolder.resetRequestAttributes();
  }

  @Test
  void serviceOrganizationIsTransportAndNeverAPhysicalOrFinancialFilter() {
    UUID organization = UUID.randomUUID();
    var request = new MockHttpServletRequest();
    request.addHeader("X-Principal-Type", "service");
    request.addHeader("X-Organization-Id", organization.toString());
    request.addParameter("organization_id", organization.toString());
    RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    var parameters = new CreditRequestParameters(Map.of("organization_id", organization.toString()));
    parameters.validate(false, false);
    assertThat(parameters.course(COURSE, null, false, CLOCK).course()).isEqualTo(COURSE);
    assertThat(parameters.calls(CLOCK).filters()).doesNotContainKey("organization_id");
  }

  @Test
  void humanOrConflictingOrganizationParameterIsRejected() {
    UUID organization = UUID.randomUUID();
    var request = new MockHttpServletRequest();
    request.addHeader("X-Principal-Type", "user");
    request.addHeader("X-Organization-Id", organization.toString());
    request.addParameter("organization_id", organization.toString());
    RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    assertThatThrownBy(() -> new CreditRequestParameters(Map.of("organization_id", organization.toString())))
        .isInstanceOf(InvalidConsumptionParameterException.class);
    request.removeHeader("X-Principal-Type");
    request.addHeader("X-Principal-Type", "service");
    assertThatThrownBy(() -> new CreditRequestParameters(Map.of("organization_id", UUID.randomUUID().toString())))
        .isInstanceOf(InvalidConsumptionParameterException.class);
    request.setParameter("organization_id", "invalid");
    assertThatThrownBy(() -> new CreditRequestParameters(Map.of("organization_id", "invalid")))
        .isInstanceOf(InvalidConsumptionParameterException.class);
  }

  @Test
  void organizationParameterOutsideAServiceRequestIsRejected() {
    String organization = UUID.randomUUID().toString();
    assertThatThrownBy(() -> new CreditRequestParameters(Map.of("organization_id", organization)))
        .isInstanceOf(InvalidConsumptionParameterException.class);

    var request = new MockHttpServletRequest();
    request.addHeader("X-Principal-Type", "service");
    RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    assertThatThrownBy(() -> new CreditRequestParameters(Map.of("organization_id", organization)))
        .isInstanceOf(InvalidConsumptionParameterException.class);
  }

  @Test
  void platformSummaryTakesOnlyThePeriodAndTheGranularityOfACourseSummary() {
    var defaults = new CreditRequestParameters(Map.of()).platform(CLOCK);
    assertThat(defaults.period()).isEqualTo(new CreditRequestParameters(Map.of()).course(COURSE, null, false, CLOCK).period());
    assertThat(defaults.granularity()).isEqualTo(Granularity.DAY);
    assertThat(new CreditRequestParameters(Map.of("from", "2026-10-01", "to", "2026-10-23", "granularity", "week"))
        .platform(CLOCK).granularity()).isEqualTo(Granularity.WEEK);
    for (var foreign : List.of(Map.of("course_cohort_id", COURSE.toString()), Map.of("student_id", STUDENT.toString()),
        Map.of("from", "2020-01-01", "to", "2026-01-01"))) {
      assertThatThrownBy(() -> new CreditRequestParameters(foreign).platform(CLOCK))
          .as(foreign.toString()).isInstanceOf(InvalidConsumptionParameterException.class);
    }
  }

  @Test
  void validDefaultsAdministrativeViewsAndPhysicalFiltersAreTyped() {
    var own = new CreditRequestParameters(Map.of("course_cohort_id", COURSE.toString()));
    own.validate(false, false);
    assertThat(own.requiredUuid("course_cohort_id")).isEqualTo(COURSE);
    assertThat(own.period(CLOCK, true)).isNull();
    assertThat(own.history(COURSE, STUDENT, false, CLOCK).limit()).isEqualTo(20);
    var admin = new CreditRequestParameters(Map.of("view", "events", "operation_id", COURSE.toString(), "limit", "100"));
    admin.validate(true, true);
    assertThat(admin.history(COURSE, STUDENT, true, CLOCK).view()).isEqualTo(CreditHistoryQuery.View.EVENTS);
    var calls = new CreditRequestParameters(Map.of("model", "fixture", "financial_student_id", STUDENT.toString(),
        "domain", "tutor", "from", "2026-10-01", "to", "2026-10-23")).calls(CLOCK);
    assertThat(calls.filters()).containsEntry("financial_student_id", STUDENT.toString());
    assertThat(calls.period().from().toString()).isEqualTo("2026-10-01");
  }

  @Test
  void invalidFieldsUuidsDatesLimitsViewsAndLabelsAreRejected() {
    assertThatThrownBy(() -> new CreditRequestParameters(Map.of()).requiredUuid("course_cohort_id"))
        .isInstanceOf(InvalidConsumptionParameterException.class);
    for (var field : Map.of("student_id", "untrusted", "course_cohort_id", "bad", "view", "bad", "limit", "bad",
        "from", "not-a-date", "cursor", "opaque").entrySet()) {
      var request = new CreditRequestParameters(Map.of(field.getKey(), field.getValue()));
      assertThatThrownBy(() -> {
        request.validate(false, false);
        request.requiredUuid("course_cohort_id");
      }).isInstanceOf(InvalidConsumptionParameterException.class);
    }
    for (String limit : new String[] {"0", "101", "invalid"}) {
      assertThatThrownBy(() -> new CreditRequestParameters(Map.of("limit", limit)).history(COURSE, STUDENT, true, CLOCK))
          .isInstanceOf(InvalidConsumptionParameterException.class);
    }
    for (String view : new String[] {"EVENTS", "invalid"}) {
      assertThatThrownBy(() -> new CreditRequestParameters(Map.of("view", view)).history(COURSE, STUDENT, false, CLOCK))
          .isInstanceOf(InvalidConsumptionParameterException.class);
    }
    assertThatThrownBy(() -> new CreditRequestParameters(Map.of("unknown", "x")).calls(CLOCK))
        .isInstanceOf(InvalidConsumptionParameterException.class);
    var period = new CreditRequestParameters(Map.of()).period(CLOCK, false);
    for (Map<String, String> filters : List.of(Map.of("model", ""), Map.of("provider", "x".repeat(201)),
        Map.of("domain", "invalid"), Map.of("attempt_id", "invalid"), Map.of("column", "x"))) {
      assertThatThrownBy(() -> new CreditCallQuery(period, filters, null, 20))
          .isInstanceOf(InvalidConsumptionParameterException.class);
    }
  }

  @Test
  void courseDefaultsAndReadOnlyViewsCannotBeBroadenedThroughQueryParameters() {
    var query = new CreditRequestParameters(Map.of()).course(COURSE, null, false, CLOCK);
    assertThat(query.granularity().wire()).isEqualTo("day");
    assertThat(query.limit()).isEqualTo(20);
    assertThat(new CreditRequestParameters(Map.of()).course(COURSE, STUDENT, true, CLOCK).period()).isNull();
    for (Map<String, String> values : List.of(Map.of("student_id", STUDENT.toString()), Map.of("view", "EVENTS"),
        Map.of("course_cohort_id", COURSE.toString()), Map.of("limit", "101"), Map.of("granularity", "invalid"))) {
      assertThatThrownBy(() -> new CreditRequestParameters(values).course(COURSE, null, false, CLOCK))
          .isInstanceOf(InvalidConsumptionParameterException.class);
    }
    assertThatThrownBy(() -> new CreditRequestParameters(Map.of("view", "EVENTS")).course(COURSE, STUDENT, true, CLOCK))
        .isInstanceOf(InvalidConsumptionParameterException.class);
  }
}

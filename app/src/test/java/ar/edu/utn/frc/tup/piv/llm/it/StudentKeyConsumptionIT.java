package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.AiCallLogRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.JdbcCourseConsumptionQueries;
import ar.edu.utn.frc.tup.piv.llm.application.model.ConsumptionTotals;
import ar.edu.utn.frc.tup.piv.llm.application.model.ProviderConsumption;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.ConsumptionFilter;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.CourseConsumptionQuery;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.CourseStudentUsageQuery;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

/** Lo gastado con la key de un alumno (STUDENT) no es de la plataforma: queda fuera de los créditos,
 * de los topes del sistema y del uso de la plataforma por alumno. El reporte de keys personales de
 * los docentes sigue contando solo USER. */
@Transactional
class StudentKeyConsumptionIT extends AbstractIntegrationIT {
  private static final String PROVIDER = "byok-consumption";
  private static final Instant DAY = Instant.parse("2026-10-02T12:00:00Z");
  private static final ConsumptionFilter PERIOD =
      new ConsumptionFilter(LocalDate.parse("2026-10-01"), LocalDate.parse("2026-10-03"), false);

  @Autowired private JdbcCourseConsumptionQueries queries;
  @Autowired private AiCallLogRepository callLog;

  private final UUID course = UUID.randomUUID();
  private final UUID student = UUID.randomUUID();

  @BeforeEach
  void seed() {
    ownCourse(course);
    jdbc.update("delete from llm.ai_call_log where provider = ?", PROVIDER);
    call("GLOBAL", "1.00");
    call("USER", "2.00");
    call("STUDENT", "4.00");
    call(null, "8.00");
  }

  private void call(String scope, String cost) {
    jdbc.update("insert into llm.ai_call_log (occurred_at, organization_id, function_key, provider, model, domain,"
        + " course_cohort_id, user_id, course_ai_enabled, input_tokens, output_tokens, cost_usd, latency_ms, outcome,"
        + " attempts, credential_id, credential_scope) values (?, ?, 'TUTOR', ?, 'm1', 'tutor', ?, ?, true, 10, 10, ?,"
        + " 1, 'OK', 1, ?, ?::llm.provider_credential_scope)",
        Timestamp.from(DAY), TestOrganization.ID, PROVIDER, course, student, new BigDecimal(cost), UUID.randomUUID(),
        scope);
  }

  private CourseConsumptionQuery query() {
    return new CourseConsumptionQuery(course, PERIOD, PROVIDER, null);
  }

  @Test
  void courseConsumptionOfThePlatformLeavesOutStudentAndPersonalKeys() {
    List<ProviderConsumption> platform = queries.byProvider(query());

    assertThat(platform).singleElement().satisfies(provider -> {
      assertThat(provider.totals().calls()).isEqualTo(2);
      assertThat(provider.totals().costUsd()).isEqualByComparingTo("9.00");
    });
    assertThat(queries.byDomain(query())).singleElement()
        .satisfies(domain -> assertThat(domain.totals().calls()).isEqualTo(2));
  }

  @Test
  void theTeacherPersonalKeysReportStaysExactlyUser() {
    ConsumptionTotals personal = queries.personalKeys(query());

    assertThat(personal.calls()).isEqualTo(1);
    assertThat(personal.costUsd()).isEqualByComparingTo("2.00");
  }

  @Test
  void theStudentUsageOfThePlatformDoesNotCountStudentKeyCalls() {
    var students = new CourseStudentUsageQuery(course, PERIOD, 0, 10);

    assertThat(queries.students(students)).singleElement().satisfies(usage -> assertThat(usage.calls()).isEqualTo(2));
    assertThat(queries.studentCount(students)).isEqualTo(1);
  }

  @Test
  void theSystemCapsDoNotCountStudentKeyCalls() {
    // A call before the period stays out of the exact total.
    jdbc.update("delete from llm.ai_call_log where provider <> ?", PROVIDER);
    jdbc.update("insert into llm.ai_call_log (occurred_at, organization_id, function_key, provider, model, domain,"
        + " input_tokens, output_tokens, cost_usd, latency_ms, outcome, attempts) values (?, ?, 'TUTOR', ?, 'm1',"
        + " 'tutor', 1, 1, 100.00, 1, 'OK', 1)", Timestamp.from(DAY.minusSeconds(3600)), TestOrganization.ID, PROVIDER);

    var usage = callLog.successfulUsageSince(DAY.minusSeconds(60)).stream()
        .filter(day -> TestOrganization.ID.equals(day.organizationId())).toList();

    assertThat(usage).singleElement()
        .satisfies(day -> assertThat(day.costUsd()).isEqualByComparingTo("9.00"));
  }
}

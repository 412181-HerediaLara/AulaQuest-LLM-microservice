package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.model.AiCallEntry;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationCallEntry;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiCallLogPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiConsumptionQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallLogWriter;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.CalibrationCallRecorder;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayBudgetRestorer;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.DefaultApplicationArguments;

/** Calibración en ai_call_log con Postgres real: la fila se guarda como CALIBRATION sin alumno,
 * no cuenta para topes, presupuestos ni cuotas, y el restaurador arranca con esas filas. */
@DisplayName("Calibración — registro en ai_call_log sin topes ni cuotas")
class CalibrationAiCallLogIT extends AbstractIntegrationIT {

  private static final UUID COURSE = UUID.fromString("c0a80101-0000-4000-8000-0000000000c1");
  private static final UUID USER = UUID.fromString("7b1d6c1e-4d7a-4f4e-9a55-0c2f1d3b8a11");

  @Autowired AiCallLogPort callLog;
  @Autowired AiConsumptionQueryPort consumption;
  @Autowired GatewayUsageLog usageLog;
  @Autowired GatewayBudgetRestorer restorer;

  @BeforeEach
  void clean() {
    purgeCallLog(null);
    ownCourse(COURSE);
  }

  private static AiCallEntry tutorCall(BigDecimal cost) {
    var attribution = new AiCallAttribution(AiCallDomain.TUTOR, COURSE, USER);
    return new AiCallEntry(
        Instant.now(),
        new AiCallEntry.Call(ModelFunction.TUTOR, "acme", "m1"),
        attribution,
        Boolean.TRUE,
        new AiCallEntry.Measure(100, 20, cost, 50L, "OK", 1),
        new AiCallEntry.Trace("req-tutor", null));
  }

  private CalibrationCallEntry calibrationCall(BigDecimal cost) {
    return new CalibrationCallEntry(
        Instant.now(),
        "acme",
        "m1",
        new AiCallAttribution(AiCallDomain.PLATFORM, COURSE, null),
        null,
        new AiCallEntry.Measure(675, 85, cost, 120L, "OK", 2),
        new AiCallEntry.Trace("req-cal", null));
  }

  @Test
  @DisplayName("Una calibración deja su fila como CALIBRATION, sin alumno y con el curso")
  void calibrationLogicalCallLeavesOneRowWithoutStudent() {
    var recorder = new CalibrationCallRecorder(AiCallLogWriter.synchronous(callLog), usageLog);

    AiCallScope.with(new AiCallAttribution(AiCallDomain.PLATFORM, COURSE, USER), () -> {
      recorder.record("acme", "m1", new CalibrationCallRecorder.Result(675, 85, 120L, "OK", 2));
      return null;
    });

    var row = jdbc.queryForMap("select function_key, user_id, course_cohort_id, domain, attempts,"
        + " input_tokens, output_tokens, outcome, organization_id, notebook_credit_usage from llm.ai_call_log");
    assertThat(row.get("function_key")).isEqualTo("CALIBRATION");
    assertThat(row.get("user_id")).isNull();
    assertThat(row.get("course_cohort_id")).isEqualTo(COURSE);
    assertThat(row.get("domain")).isEqualTo("platform");
    assertThat(row.get("attempts")).isEqualTo(2);
    assertThat(row.get("input_tokens")).isEqualTo(675);
    assertThat(row.get("output_tokens")).isEqualTo(85);
    assertThat(row.get("outcome")).isEqualTo("OK");
    assertThat(row.get("organization_id")).isNotNull();
    assertThat(row.get("notebook_credit_usage")).isEqualTo(false);
  }

  @Test
  @DisplayName("Las filas de calibración no suman en topes del sistema ni en el consumo del alumno o del curso")
  void calibrationRowsDoNotCountForBudgetsOrQuotas() {
    callLog.save(tutorCall(new BigDecimal("1.00")));
    callLog.saveCalibration(calibrationCall(new BigDecimal("5.00")));

    var since = Instant.now().minus(1, ChronoUnit.DAYS);
    var usage = callLog.successfulUsageSince(since);
    assertThat(usage).hasSize(1);
    assertThat(usage.getFirst().function()).isEqualTo(ModelFunction.TUTOR);
    assertThat(usage.getFirst().calls()).isEqualTo(1);
    assertThat(usage.getFirst().costUsd()).isEqualByComparingTo("1.00");

    assertThat(consumption.consumedInCourse(COURSE, true)).isEqualByComparingTo("1.00");
    assertThat(consumption.consumedByUser(COURSE, true)).containsOnlyKeys(USER);
    assertThat(consumption.consumedByUser(COURSE, true).get(USER)).isEqualByComparingTo("1.00");
  }

  @Test
  @DisplayName("El restaurador de topes arranca bien con filas de calibración en el registro")
  void budgetRestorerStartsWithCalibrationRows() {
    callLog.saveCalibration(calibrationCall(new BigDecimal("5.00")));
    callLog.save(tutorCall(new BigDecimal("1.00")));

    restorer.run(new DefaultApplicationArguments());

    assertThat(jdbc.queryForObject(
        "select count(*) from llm.ai_call_log where function_key = 'CALIBRATION'", Integer.class))
        .isEqualTo(1);
  }
}

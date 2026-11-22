package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationCallEntry;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.MDC;

/** La fila de calibración no lleva alumno, usa el costo de la tarifa y nunca lanza. */
class CalibrationAiCallLogRecorderTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID USER = UUID.randomUUID();
  private static final UUID ORGANIZATION = UUID.randomUUID();

  private final AiCallLogWriter writer = mock(AiCallLogWriter.class);
  private final GatewayUsageLog usage = mock(GatewayUsageLog.class);
  private final OrganizationScopeContext organizations = mock(OrganizationScopeContext.class);
  private final CalibrationCallRecorder recorder = new CalibrationCallRecorder(writer, usage, organizations);

  @AfterEach
  void clearTrace() {
    MDC.remove(TraceContext.REQUEST_ID_MDC_KEY);
    MDC.remove(TraceContext.TRACEPARENT_MDC_KEY);
  }

  @Test
  void theRowHasNoStudentAndTakesTheTariffCostOrganizationAndTrace() {
    when(usage.costOf("openai-compatible", "openai/gpt-oss-120b", 3, 2)).thenReturn(new BigDecimal("0.00012"));
    when(organizations.organizationId()).thenReturn(Optional.of(ORGANIZATION));
    MDC.put(TraceContext.REQUEST_ID_MDC_KEY, "req-9");
    MDC.put(TraceContext.TRACEPARENT_MDC_KEY, "00-trace-01");

    AiCallScope.with(new AiCallAttribution(AiCallDomain.PLATFORM, COURSE, USER), () -> {
      recorder.record("openai-compatible", "openai/gpt-oss-120b", new CalibrationCallRecorder.Result(3, 2, 40L, "OK", 2));
      return null;
    });

    var captor = ArgumentCaptor.forClass(CalibrationCallEntry.class);
    verify(writer).writeCalibration(captor.capture());
    var entry = captor.getValue();
    assertThat(entry.attribution().userId()).isNull();
    assertThat(entry.attribution().courseCohortId()).isEqualTo(COURSE);
    assertThat(entry.attribution().domain()).isEqualTo(AiCallDomain.PLATFORM);
    assertThat(entry.organizationId()).isEqualTo(ORGANIZATION);
    assertThat(entry.measure().costUsd()).isEqualByComparingTo("0.00012");
    assertThat(entry.measure().outcome()).isEqualTo("OK");
    assertThat(entry.measure().attempts()).isEqualTo(2);
    assertThat(entry.trace().requestId()).isEqualTo("req-9");
    assertThat(entry.trace().traceparent()).isEqualTo("00-trace-01");
  }

  @Test
  void aFailingWriterNeverBreaksTheCalibrationCall() {
    doThrow(new IllegalStateException("base caída")).when(writer).writeCalibration(any());

    recorder.record("openai-compatible", "openai/gpt-oss-120b",
        new CalibrationCallRecorder.Result(0, 0, 5L, "TIMEOUT", 1));

    verify(writer).writeCalibration(any());
  }
}

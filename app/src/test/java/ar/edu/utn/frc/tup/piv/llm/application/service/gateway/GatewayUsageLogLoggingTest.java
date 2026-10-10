package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.model.AiCallEntry;
import ar.edu.utn.frc.tup.piv.llm.application.model.AiDailyUsage;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiCallLogPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog.CallIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog.CallMetrics;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog.CallOutcome;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog.Outcome;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessResourceFailureException;

/** CA6: lo que el registro escribe en los logs no incluye pedidos ni respuestas. */
class GatewayUsageLogLoggingTest {

  private static final String SECRET_PROMPT = "PROMPT-SECRETO-no-debe-aparecer";

  private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
  private final Logger logger = (Logger) LoggerFactory.getLogger(AiCallLogWriter.class);

  @BeforeEach
  void attach() {
    appender.start();
    logger.addAppender(appender);
  }

  @AfterEach
  void detach() {
    logger.detachAppender(appender);
  }

  @Test
  void persistenceFailureLogsOnlyFunctionAndOutcome() {
    var port =
        new AiCallLogPort() {
          @Override
          public void save(AiCallEntry entry) {
            throw new DataAccessResourceFailureException("base caída");
          }

          @Override
          public List<AiDailyUsage> successfulUsageSince(Instant since) {
            return List.of();
          }
        };
    var usage =
        new GatewayUsageLog(
            null,
            new AiCallCostCalculator(new GatewayProperties(), null),
            AiCallLogWriter.synchronous(port),
            null);

    usage.record(
        new CallOutcome(
            new CallIdentity(ModelFunction.TUTOR, "acme", "m1"),
            new CallMetrics(10L, Outcome.OK, SECRET_PROMPT.length(), 1, 1)));

    assertThat(appender.list).hasSize(1);
    assertThat(appender.list.getFirst().getFormattedMessage())
        .isEqualTo("No se pudo persistir la llamada de IA function=TUTOR outcome=OK")
        .doesNotContain(SECRET_PROMPT);
  }
}

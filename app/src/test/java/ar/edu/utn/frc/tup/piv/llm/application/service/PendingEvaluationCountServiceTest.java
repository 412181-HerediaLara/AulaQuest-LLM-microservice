package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.PendingEvaluationCount;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PendingEvaluationCountPort;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

/** Conteo de intentos sin nota de un curso (US #4996): lo que devuelve y lo que deja en el log. */
class PendingEvaluationCountServiceTest {
  private final UUID course = UUID.randomUUID();
  private final PendingEvaluationCountPort port = mock(PendingEvaluationCountPort.class);
  private final PendingEvaluationCountService service = new PendingEvaluationCountService(port);
  private final Logger logger = (Logger) LoggerFactory.getLogger(PendingEvaluationCountService.class);
  private final ListAppender<ILoggingEvent> appender = new ListAppender<>();

  @BeforeEach
  void captureTheLog() {
    appender.start();
    logger.addAppender(appender);
  }

  @AfterEach
  void releaseTheLog() {
    logger.detachAppender(appender);
  }

  @Test
  void itReturnsTheCountOfThePortUnchanged() {
    var counted = new PendingEvaluationCount(course, 3, Instant.parse("2026-10-01T12:00:00Z"));
    when(port.countFor(course)).thenReturn(counted);

    var result = service.countFor(course, new CallerIdentity("courses-service", null, "req-1", "tp-1"));

    assertThat(result).isSameAs(counted);
    verify(port).countFor(course);
  }

  @Test
  void eachQueryLeavesOneLogLineWithTheCallerTheCourseAndTheCount() {
    UUID user = UUID.randomUUID();
    when(port.countFor(course)).thenReturn(new PendingEvaluationCount(course, 2, Instant.now()));

    service.countFor(course, new CallerIdentity("courses-service", user, "req-1", "tp-1"));

    assertThat(appender.list)
        .singleElement()
        .satisfies(
            event -> {
              assertThat(event.getLevel()).isEqualTo(Level.INFO);
              assertThat(event.getFormattedMessage())
                  .contains("servicio=courses-service", "usuario=" + user, "curso=" + course)
                  .contains("pendientes=2");
            });
  }

  @Test
  void aQueryWithoutADelegatedUserIsLoggedWithoutOne() {
    when(port.countFor(course)).thenReturn(new PendingEvaluationCount(course, 0, null));

    var result = service.countFor(course, new CallerIdentity("courses-service", null, "req-1", "tp-1"));

    assertThat(result.pendingCount()).isZero();
    assertThat(result.oldestPendingAt()).isNull();
    assertThat(appender.list)
        .singleElement()
        .satisfies(event -> assertThat(event.getFormattedMessage()).contains("usuario=null", "pendientes=0"));
  }
}

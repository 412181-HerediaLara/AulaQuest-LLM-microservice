package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationResultEventPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationResultEventPort.Correlation;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationResultEventPort.Failure;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationResultEventPort.Result;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationRunExecutionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Cierra una corrida de calibración y publica su resultado (PAR-14 o falla
 * técnica) en una sola transacción, para que el cierre de la corrida y el
 * evento del outbox sean atómicos (patrón Transactional Outbox). */
@Service
public class CalibrationResultPublisher {

  /** Persistencia del cierre de la corrida. */
  private final CalibrationRunExecutionPort runs;
  /** Publicador del hecho en el outbox. */
  private final CalibrationResultEventPort events;
  /** Fábrica de correlación de los caminos sin request HTTP. */
  private final CorrelationFactory correlationFactory;

  /** @param runsParam persistencia del cierre de corrida
   * @param eventsParam publicador del hecho en el outbox
   * @param correlationFactoryParam fábrica de correlación sin request */
  public CalibrationResultPublisher(CalibrationRunExecutionPort runsParam,
      CalibrationResultEventPort eventsParam, CorrelationFactory correlationFactoryParam) {
    this.runs = Objects.requireNonNull(runsParam, "runs es obligatorio");
    this.events = Objects.requireNonNull(eventsParam, "events es obligatorio");
    this.correlationFactory =
        Objects.requireNonNull(correlationFactoryParam, "correlationFactory es obligatorio");
  }

  /** Cierra la corrida y publica su resultado; sin curso o ya cerrada, no publica.
   * @param runId corrida que terminó
   * @param courseId curso-cohorte dueño de la corrida; nulo en plataforma
   * @param metrics métricas PAR-14 calculadas
   * @param dimensionDeviations desvío máximo absoluto por dimensión */
  @Transactional
  public void completeAndPublish(UUID runId, UUID courseId, CalibrationMetrics.Result metrics,
      Map<String, BigDecimal> dimensionDeviations) {
    // Una corrida cancelada o cerrada por otro camino no anuncia resultado.
    boolean closed =
        runs.finish(runId, metrics.passed(), metrics.maeFinal(), metrics.maxIndividualError());
    if (!closed || courseId == null) {
      return;
    }
    String eventType = metrics.passed()
        ? CalibrationResultEventPort.APPROVED : CalibrationResultEventPort.OUT_OF_TOLERANCE;
    UUID eventId = CalibrationResultEventPort.eventId(runId, eventType);
    CorrelationFactory.Correlation resolved = correlationFactory.resolve(null, null, eventId);
    events.publish(
        new Result(eventId, courseId, runId, metrics.passed(), metrics.maeFinal(),
            dimensionDeviations, OffsetDateTime.now()),
        new Correlation(resolved.requestId(), resolved.traceparent()));
  }

  /** Falla la corrida y publica la falla; sin curso o ya cerrada, no publica.
   * @param runId corrida que falló
   * @param courseId curso-cohorte dueño de la corrida; nulo si no se conoce
   * @param code código estable de la falla
   * @param detail detalle seguro para mostrar, guardado en la corrida */
  @Transactional
  public void failAndPublish(UUID runId, UUID courseId, String code, String detail) {
    // Ya cerrada (p. ej. aprobada): una falla posterior no contradice su
    // resultado.
    boolean failed = runs.fail(runId, code, detail);
    if (!failed || courseId == null) {
      return;
    }
    UUID eventId = CalibrationResultEventPort.eventId(runId, CalibrationResultEventPort.RUN_FAILED);
    CorrelationFactory.Correlation resolved = correlationFactory.resolve(null, null, eventId);
    events.publishFailure(
        new Failure(eventId, courseId, runId, code, OffsetDateTime.now()),
        new Correlation(resolved.requestId(), resolved.traceparent()));
  }
}

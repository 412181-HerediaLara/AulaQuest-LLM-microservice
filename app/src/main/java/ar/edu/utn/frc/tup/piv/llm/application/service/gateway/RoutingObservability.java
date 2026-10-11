package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RoutingAuditPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext;
import java.util.concurrent.Semaphore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** Publica la historia cerrada sin afectar el resultado principal.
 * La persistencia durable es mejor esfuerzo fuera de la respuesta.
 * Puede perderse si el proceso termina antes de completar la escritura. */
@Component
public final class RoutingObservability {
  /** Mínimo válido de auditorías pendientes. */
  private static final int MIN_PENDING_AUDITS = 1;
  /** Máximo de auditorías que pueden esperar o escribir fuera de la respuesta. */
  private static final int MAX_PENDING_AUDITS = 32;
  /** Diagnósticos sanitizados de fallos de observabilidad. */
  private static final Logger LOG = LoggerFactory.getLogger(RoutingObservability.class);
  /** Escritura durable de mejor esfuerzo. */
  private final RoutingAuditPort audit;
  /** Métricas agregadas. */
  private final RoutingMetrics metrics;
  /** Evita que auditorías lentas acumulen hilos y conexiones del pool. */
  private final Semaphore auditPermits;

  /** @param auditParam persistencia de auditoría
   * @param metricsParam métricas de routing */
  @Autowired
  public RoutingObservability(RoutingAuditPort auditParam, RoutingMetrics metricsParam) {
    this(auditParam, metricsParam, MAX_PENDING_AUDITS);
  }

  /** @param auditParam persistencia de auditoría
   * @param metricsParam métricas de routing
   * @param maxPendingAudits máximo de escrituras pendientes */
  public RoutingObservability(
      RoutingAuditPort auditParam, RoutingMetrics metricsParam, int maxPendingAudits) {
    if (maxPendingAudits < MIN_PENDING_AUDITS) {
      throw new IllegalArgumentException("maxPendingAudits debe ser positivo");
    }
    audit = auditParam;
    metrics = metricsParam;
    auditPermits = new Semaphore(maxPendingAudits);
  }

  /** Publica métricas y auditoría con identidad de la operación.
   * @param trail recorrido finalizado
   * @param actor identidad del llamador, si está disponible */
  public void record(RoutingAuditTrail trail, CallerIdentity actor) {
    CallerIdentity correlated = correlatedActor(actor);
    var event = trail.finish(correlated);
    try {
      metrics.record(event);
    } catch (RuntimeException ignored) {
      LOG.warn("No se pudieron registrar métricas de routing");
    }
    if (correlated != null && correlated.delegatedUserId() != null) {
      dispatchAudit(event);
    }
  }

  private void dispatchAudit(ar.edu.utn.frc.tup.piv.llm.application.model.RoutingAuditEvent event) {
    if (!auditPermits.tryAcquire()) {
      LOG.warn("Se descartó auditoría de routing por capacidad agotada");
      return;
    }
    try {
      Thread.startVirtualThread(() -> recordAudit(event));
    } catch (RuntimeException ignored) {
      auditPermits.release();
      LOG.warn("No se pudo despachar auditoría de routing");
    }
  }

  private void recordAudit(ar.edu.utn.frc.tup.piv.llm.application.model.RoutingAuditEvent event) {
    try {
      audit.record(event);
    } catch (RuntimeException ignored) {
      LOG.warn("No se pudo registrar auditoría de routing");
    } finally {
      auditPermits.release();
    }
  }

  private static CallerIdentity correlatedActor(CallerIdentity actor) {
    if (actor == null) {
      return null;
    }
    String requestId = TraceContext.isValidRequestId(actor.requestId())
        ? actor.requestId() : MDC.get(TraceContext.REQUEST_ID_MDC_KEY);
    String traceparent = TraceContext.isValidTraceparent(actor.traceparent())
        ? actor.traceparent() : MDC.get(TraceContext.TRACEPARENT_MDC_KEY);
    return new CallerIdentity(actor.serviceId(), actor.delegatedUserId(),
        TraceContext.isValidRequestId(requestId) ? requestId : null,
        TraceContext.isValidTraceparent(traceparent) ? traceparent : null,
        actor.user());
  }
}

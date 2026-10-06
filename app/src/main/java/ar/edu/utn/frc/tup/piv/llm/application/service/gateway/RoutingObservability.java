package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RoutingAuditPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;

/** Publica la historia cerrada sin afectar el resultado principal. */
@Component
public final class RoutingObservability {
  /** Diagnósticos sanitizados de fallos de observabilidad. */
  private static final Logger LOG = LoggerFactory.getLogger(RoutingObservability.class);
  /** Escritura durable. */
  private final RoutingAuditPort audit;
  /** Métricas agregadas. */
  private final RoutingMetrics metrics;

  /** @param auditParam persistencia de auditoría
   * @param metricsParam métricas de routing */
  public RoutingObservability(RoutingAuditPort auditParam, RoutingMetrics metricsParam) {
    audit = auditParam;
    metrics = metricsParam;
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
      Thread.startVirtualThread(() -> recordAudit(event));
    }
  }

  private void recordAudit(ar.edu.utn.frc.tup.piv.llm.application.model.RoutingAuditEvent event) {
    try {
      audit.record(event);
    } catch (RuntimeException ignored) {
      LOG.warn("No se pudo registrar auditoría de routing");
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
        TraceContext.isValidTraceparent(traceparent) ? traceparent : null);
  }
}

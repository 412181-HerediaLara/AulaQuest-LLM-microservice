package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.model.RoutingAuditEvent;
import ar.edu.utn.frc.tup.piv.llm.application.model.RoutingAuditEvent.Attempt;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RoutingAuditPort;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Repository;

/** Adapta el recorrido tipado a la bitácora durable append-only existente. */
@Repository
public final class JdbcRoutingAuditAdapter implements RoutingAuditPort {
  /** Escritura append-only ya utilizada por otras acciones. */
  private final AuditRepository audit;
  /** Serializador del contrato JSON de details. */
  private final ObjectMapper mapper;

  /** @param auditParam repositorio JDBC existente
   * @param mapperParam serializador JSON configurado */
  public JdbcRoutingAuditAdapter(AuditRepository auditParam, ObjectMapper mapperParam) {
    audit = auditParam;
    mapper = mapperParam;
  }

  /** Guarda un evento por operación terminada. */
  @Override
  public void record(RoutingAuditEvent event) {
    try {
      audit.record("gateway.routing.completed", "model-routing", event.operationId(),
          event.actor(), mapper.writeValueAsString(details(event)));
    } catch (JsonProcessingException exception) {
      throw new IllegalStateException("No se pudo serializar auditoría de routing", exception);
    }
  }

  private static Map<String, Object> details(RoutingAuditEvent event) {
    Map<String, Object> result = new LinkedHashMap<>();
    result.put("function", event.summary().function().name());
    result.put("outcome", event.summary().outcome().name());
    result.put("final_deployment_id", event.summary().finalDeploymentId());
    result.put("duration_ms", event.summary().durationMs());
    result.put("return_to_primary", event.summary().returnToPrimary());
    List<Map<String, Object>> attempts = new ArrayList<>();
    for (Attempt attempt : event.attempts()) {
      attempts.add(attemptDetails(attempt));
    }
    result.put("attempts", attempts);
    return result;
  }

  private static Map<String, Object> attemptDetails(Attempt attempt) {
    Map<String, Object> result = new LinkedHashMap<>();
    result.put("priority", attempt.target().priority());
    result.put("deployment_id", attempt.target().deploymentId());
    result.put("provider_key", attempt.target().providerKey());
    result.put("model", attempt.target().model());
    result.put("result", attempt.result().name());
    result.put("duration_ms", attempt.durationMs());
    if (attempt.failure() != null) {
      result.put("signal", attempt.failure().signal().name());
    }
    if (attempt.failure() != null && attempt.failure().failureCategory() != null) {
      result.put("failure_category", attempt.failure().failureCategory().name());
    }
    if (attempt.failure() != null) {
      result.put("decision", attempt.failure().decision().name());
    }
    return result;
  }
}

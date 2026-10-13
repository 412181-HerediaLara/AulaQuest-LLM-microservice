package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.RoutingAuditEvent;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RoutingAuditPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.InvocationFailurePolicy.Action;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.InvocationFailurePolicy.Signal;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class RoutingAuditPersistenceIT extends AbstractIntegrationIT {
  private final RoutingAuditPort audit;

  @Autowired
  RoutingAuditPersistenceIT(RoutingAuditPort auditParam) {
    audit = auditParam;
  }

  @Test
  void persistsOneCorrelatedOrderedChainInExistingAuditEvents() throws Exception {
    UUID operationId = UUID.randomUUID();
    UUID primary = UUID.randomUUID();
    UUID backup = UUID.randomUUID();
    var actor = new CallerIdentity("chat-service", UUID.randomUUID(), "ABC", null);
    var event = new RoutingAuditEvent(operationId, actor,
        new RoutingAuditEvent.Summary(ModelFunction.TUTOR, RoutingAuditEvent.Outcome.SUCCESS,
            backup, 42, false), List.of(
                new RoutingAuditEvent.Attempt(
                    new RoutingAuditEvent.Target(0, primary, "fake", "model-A"),
                    RoutingAuditEvent.Result.FAILED, 20,
                    new RoutingAuditEvent.Failure(Signal.PROVIDER,
                        ProviderFailureCategory.PROVIDER_FAILURE, Action.NEXT_CANDIDATE)),
                new RoutingAuditEvent.Attempt(
                    new RoutingAuditEvent.Target(1, backup, "fake", "model-B"),
                    RoutingAuditEvent.Result.SUCCESS, 18, null)));

    audit.record(event);

    var row = jdbc.queryForMap("select request_id, details::text as details"
        + " from llm.audit_events where resource_id=?", operationId);
    assertThat(row.get("request_id")).isEqualTo("ABC");
    var details = json.readTree((String) row.get("details"));
    assertThat(details.get("attempts")).hasSize(2);
    assertThat(details.get("attempts").get(0).get("deployment_id").asText())
        .isEqualTo(primary.toString());
    assertThat(details.get("attempts").get(1).get("deployment_id").asText())
        .isEqualTo(backup.toString());
    assertThat(details.get("outcome").asText()).isEqualTo("SUCCESS");
  }
}

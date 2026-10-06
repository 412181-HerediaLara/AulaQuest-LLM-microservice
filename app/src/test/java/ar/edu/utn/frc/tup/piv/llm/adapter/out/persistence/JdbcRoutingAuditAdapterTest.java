package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.RoutingAuditEvent;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.InvocationFailurePolicy.Action;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.InvocationFailurePolicy.Signal;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;

class JdbcRoutingAuditAdapterTest {
  @Test
  void storesReconstructibleJsonWithoutRequestOrSecretContent() throws Exception {
    var jdbc = mock(JdbcTemplate.class);
    var mapper = new ObjectMapper();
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

    new JdbcRoutingAuditAdapter(new AuditRepository(jdbc), mapper).record(event);

    var details = ArgumentCaptor.forClass(String.class);
    verify(jdbc).update(anyString(), org.mockito.ArgumentMatchers.eq("gateway.routing.completed"),
        org.mockito.ArgumentMatchers.eq("chat-service"),
        org.mockito.ArgumentMatchers.eq(actor.delegatedUserId()),
        org.mockito.ArgumentMatchers.eq("model-routing"),
        org.mockito.ArgumentMatchers.eq(operationId), org.mockito.ArgumentMatchers.eq("ABC"),
        org.mockito.ArgumentMatchers.isNull(), details.capture());
    var json = mapper.readTree(details.getValue());
    assertThat(json.get("attempts")).hasSize(2);
    assertThat(json.get("attempts").get(0).get("failure_category").asText())
        .isEqualTo("PROVIDER_FAILURE");
    assertThat(json.get("final_deployment_id").asText()).isEqualTo(backup.toString());
    assertThat(details.getValue()).doesNotContain("ABC", "chat-service", "private prompt",
        "private reply", "credential", "Authorization", "secret");
  }
}

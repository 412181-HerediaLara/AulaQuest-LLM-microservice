package ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.configuration.MultidomainBudgetSettings;
import ar.edu.utn.frc.tup.piv.llm.configuration.MultidomainBudgetSettings.Flow;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.StudentBudgetRejected;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class MultidomainBudgetGateTest {
  private final UUID course = UUID.randomUUID();
  private final UUID student = UUID.randomUUID();
  private final CallerIdentity actor = new CallerIdentity("chat-service", student, "request", "trace");
  private final AiCallAttribution attribution = new AiCallAttribution(AiCallDomain.AGENT, course, student);
  private final IndividualBudgetInvocation individual = mock(IndividualBudgetInvocation.class);
  private final List<ModelFunction> stages = List.of(ModelFunction.EMBEDDING, ModelFunction.TUTOR);

  @Test
  void absentConfigurationNeverActivatesNewFlows() {
    var settings = new MultidomainBudgetSettings(null);
    var gate = new MultidomainBudgetGate(settings, individual);
    assertFalse(gate.enforces(Flow.AGENT_MENTION, course));
    assertEquals("legacy", gate.invoke(Flow.AGENT_MENTION, request(), new MultidomainBudgetGate.Plan(Duration.ofSeconds(1), stages), () -> "legacy"));
    // Fuera de la selección solo se consulta si la cohorte es MANAGED; V1 no cambia.
    verify(individual, times(2)).managed(course);
    verifyNoMoreInteractions(individual);
  }

  @Test
  void aManagedCohortAlwaysGoesThroughAdmissionEvenWhenItsFlowIsNotSelected() {
    var gate = new MultidomainBudgetGate(new MultidomainBudgetSettings(null), individual);
    var request = request();
    when(individual.managed(course)).thenReturn(true);
    when(individual.invokeMultidomain(eq(request), eq(Duration.ofSeconds(1)), eq(stages), any()))
        .thenThrow(new StudentBudgetRejected(StudentBudgetRejected.Code.AI_PRICING_UNAVAILABLE, null));
    for (Flow flow : Flow.values()) {
      assertTrue(gate.enforces(flow, course));
    }
    var dispatched = new java.util.concurrent.atomic.AtomicBoolean();
    var rejected = assertThrows(StudentBudgetRejected.class, () -> gate.invoke(Flow.RAG_CHAT, request,
        new MultidomainBudgetGate.Plan(Duration.ofSeconds(1), stages), () -> {
          dispatched.set(true);
          return "free";
        }));
    assertEquals(StudentBudgetRejected.Code.AI_PRICING_UNAVAILABLE, rejected.code());
    assertFalse(dispatched.get());
    verify(individual, never()).enforces(course);
  }

  @Test
  void enabledFlowStillRequiresCohortEnforcement() {
    var gate = gate();
    assertFalse(gate.enforces(Flow.AGENT_MENTION, course));
    assertFalse(gate.enforces(Flow.RAG_CHAT, course));
    assertEquals("legacy", gate.invoke(Flow.AGENT_MENTION, request(), new MultidomainBudgetGate.Plan(Duration.ofSeconds(1), stages), () -> "legacy"));
  }

  @Test
  void canonicalAdmissionReceivesStagesAndRestoresAttributionEvenOnFailure() {
    var gate = gate();
    var request = request();
    when(individual.enforces(course)).thenReturn(true);
    when(individual.invokeMultidomain(eq(request), eq(Duration.ofSeconds(1)), eq(stages), any())).thenAnswer(call -> {
      Supplier<?> body = call.getArgument(3);
      return body.get();
    });
    assertThrows(IllegalStateException.class, () -> gate.invoke(Flow.AGENT_MENTION, request,
        new MultidomainBudgetGate.Plan(Duration.ofSeconds(1), stages), () -> {
          assertEquals(attribution, AiCallScope.current());
          throw new IllegalStateException("synthetic");
        }));
    assertEquals(AiCallAttribution.NONE, AiCallScope.current());
  }

  @Test
  void namespacesAndMessageIdentityDoNotReuseTutorKeys() {
    var first = request();
    assertEquals(first.key(), request().key());
    var otherActor = new CallerIdentity("other-service", student, "request", "trace");
    assertNotEquals(first.key(), LogicalInvocationRequest.agent(otherActor, attribution, "message", "a".repeat(64)).key());
    assertNotEquals(first.key(), LogicalInvocationRequest.rag(actor, attribution, UUID.randomUUID(), "a".repeat(64)).key());
    assertThrows(RuntimeException.class, () -> LogicalInvocationRequest.agent(actor, attribution, "", "a".repeat(64)));
    assertThrows(RuntimeException.class, () -> LogicalInvocationRequest.rag(null, attribution, UUID.randomUUID(), "a".repeat(64)));
  }

  private MultidomainBudgetGate gate() {
    return new MultidomainBudgetGate(new MultidomainBudgetSettings(Set.of(Flow.AGENT_MENTION)), individual);
  }

  private LogicalInvocationRequest request() {
    return LogicalInvocationRequest.agent(actor, attribution, "message", "a".repeat(64));
  }
}

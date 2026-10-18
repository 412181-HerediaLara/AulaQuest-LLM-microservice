package ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseAiModePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GatewayEconomicPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.*;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.*;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class GatewayLogicalInvocationTest {
  private final UUID course = UUID.randomUUID();
  private final UUID student = UUID.randomUUID();
  private final CallerIdentity actor = new CallerIdentity("practice-service", student, "request", "trace");
  private final LogicalInvocationRequest request = LogicalInvocationRequest.tutor(actor,
      new AiCallAttribution(AiCallDomain.TUTOR, course, student), UUID.randomUUID(), "a".repeat(64));
  private final GatewayEconomicExecutor executor = mock(GatewayEconomicExecutor.class);
  private final CourseAiModePort modes = mock(CourseAiModePort.class);
  private final GatewayEconomicPolicyPort policy = mock(GatewayEconomicPolicyPort.class);

  @Test
  void defaultNeverConsultsPoliciesCoursesOrLedger() {
    var gateway = new GatewayLogicalInvocation(executor, List.of(policy), modes, settings(false));
    assertFalse(gateway.enabled(ModelFunction.TUTOR));
    assertEquals("legacy", gateway.invoke(request, Duration.ofSeconds(1), () -> "legacy"));
    verifyNoInteractions(policy, modes, executor);
    assertThrows(IllegalArgumentException.class, () -> new GatewayEconomicSettings(false, true, "TUTOR"));
    assertThrows(IllegalArgumentException.class, () -> new GatewayEconomicSettings(true, false, "invented"));
    assertFalse(new GatewayEconomicSettings(true, true, "").enabled(ModelFunction.TUTOR));
  }

  @Test
  void enabledRequiresOneExplicitPolicyAndKnownAiMode() {
    var gateway = new GatewayLogicalInvocation(executor, List.of(policy), modes, settings(true));
    when(policy.resolve(request)).thenReturn(Optional.empty());
    assertThrows(EconomicFailure.class, () -> gateway.invoke(request, Duration.ofSeconds(1), () -> fail("dispatch")));
    when(policy.resolve(request)).thenReturn(Optional.of(command(request)));
    for (var mode : List.of(CourseAiMode.NO_AI, CourseAiMode.UNKNOWN)) {
      when(modes.modeOf(course)).thenReturn(mode);
      assertThrows(EconomicFailure.class, () -> gateway.invoke(request, Duration.ofSeconds(1), () -> fail("dispatch")));
    }
    verifyNoInteractions(executor);
  }

  @Test
  void passesTheAuthenticatedIdentityAndExplicitTermsToTheExistingCore() {
    var gateway = new GatewayLogicalInvocation(executor, List.of(policy), modes, settings(true));
    var command = command(request);
    when(policy.resolve(request)).thenReturn(Optional.of(command));
    when(modes.modeOf(course)).thenReturn(CourseAiMode.AI_ENABLED);
    when(executor.executeOperation(eq(command), any(), any())).thenReturn("protected");
    assertEquals("protected", gateway.invoke(request, Duration.ofSeconds(1), () -> "body"));
    verify(executor).executeOperation(eq(command), argThat(value ->
        !value.isNegative() && value.compareTo(Duration.ofSeconds(1)) <= 0), any());
  }

  @Test
  void rejectsAmbiguousPoliciesAndAChangedAuthenticatedCommand() {
    when(policy.resolve(request)).thenReturn(Optional.of(command(request)));
    var duplicate = new GatewayLogicalInvocation(executor, List.of(policy, policy), modes, settings(true));
    assertThrows(EconomicFailure.class, () -> duplicate.invoke(request, Duration.ofSeconds(1), () -> fail()));
    when(modes.modeOf(course)).thenReturn(CourseAiMode.AI_ENABLED);
    var other = LogicalInvocationRequest.tutor(actor, request.attribution(), UUID.randomUUID(), "b".repeat(64));
    when(policy.resolve(request)).thenReturn(Optional.of(command(other)));
    var gateway = new GatewayLogicalInvocation(executor, List.of(policy), modes, settings(true));
    assertThrows(EconomicFailure.class, () -> gateway.invoke(request, Duration.ofSeconds(1), () -> fail()));
    assertThrows(IllegalArgumentException.class, () -> new LogicalInvocationRequest(ModelFunction.TUTOR,
        new CallerIdentity("other", student, "request", "trace"), request.attribution(), request.key()));
    verifyNoInteractions(executor);
  }

  private GatewayEconomicSettings settings(boolean charging) {
    return new GatewayEconomicSettings(true, charging, "TUTOR");
  }

  @Test
  void missingCorrelationFailsClosedWithoutChangingTheConsumerContract() {
    var incomplete = LogicalInvocationRequest.tutor(new CallerIdentity("practice-service", student, null, null),
        request.attribution(), request.key().idempotencyKey(), request.key().fingerprint());
    when(policy.resolve(incomplete)).thenReturn(Optional.of(command(incomplete)));
    when(modes.modeOf(course)).thenReturn(CourseAiMode.AI_ENABLED);
    var gateway = new GatewayLogicalInvocation(executor, List.of(policy), modes, settings(true));
    var failure = assertThrows(EconomicFailure.class,
        () -> gateway.invoke(incomplete, Duration.ofSeconds(1), () -> fail("dispatch")));
    assertEquals(EconomicFailure.Reason.MISSING_CONFIGURATION, failure.reason());
    verifyNoInteractions(executor);
  }

  private LogicalOperation command(LogicalInvocationRequest context) {
    return new LogicalOperation(context.key(), new EconomicAccount(EconomicAccount.Kind.STUDENT, course, student),
        new LogicalOperation.Terms(ModelFunction.TUTOR, "synthetic", BigDecimal.ONE),
        new LogicalOperation.Trace("request", "trace"), context.attribution());
  }
}

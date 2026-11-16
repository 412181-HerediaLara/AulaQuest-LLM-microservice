package ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.EconomicLedgerPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PhysicalAttemptPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicAccount;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.LogicalOperation;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class GatewayEconomicExecutorTest {
  private final EconomicLedgerPort ledger = mock(EconomicLedgerPort.class);
  private final PhysicalAttemptPort physical = mock(PhysicalAttemptPort.class);
  private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
  private final EconomicTelemetry telemetry = new EconomicTelemetry(registry);
  private final UUID course = UUID.randomUUID();
  private final UUID student = UUID.randomUUID();

  @Test
  void configurationDefaultsDisableObservationAndCharging() {
    new ApplicationContextRunner()
        .withBean(EconomicLedgerPort.class, () -> ledger)
        .withBean(PhysicalAttemptPort.class, () -> physical)
        .withBean(EconomicTelemetry.class, () -> telemetry)
        .withUserConfiguration(GatewayEconomicExecutor.class)
        .run(context -> {
          var executor = context.getBean(GatewayEconomicExecutor.class);
          assertReason(EconomicFailure.Reason.MISSING_CONFIGURATION, () -> executor.begin(command(), Duration.ofSeconds(10)));
          verifyNoInteractions(ledger, physical);
        });
  }

  private LogicalOperation command() {
    return new LogicalOperation(new LogicalOperation.Key("trusted", "synthetic", UUID.randomUUID(), "a".repeat(64)),
        new EconomicAccount(EconomicAccount.Kind.STUDENT, course, student),
        new LogicalOperation.Terms(ModelFunction.TUTOR, "synthetic-v1", BigDecimal.ONE),
        new LogicalOperation.Trace("synthetic-request", "synthetic-trace"),
        new AiCallAttribution(AiCallDomain.TUTOR, course, student));
  }

  private static void assertReason(EconomicFailure.Reason reason, org.junit.jupiter.api.function.Executable action) {
    assertEquals(reason, assertThrows(EconomicFailure.class, action).reason());
  }
}

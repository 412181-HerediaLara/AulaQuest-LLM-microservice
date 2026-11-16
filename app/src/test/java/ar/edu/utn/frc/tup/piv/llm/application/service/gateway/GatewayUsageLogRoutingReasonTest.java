package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.model.AiCallEntry;
import ar.edu.utn.frc.tup.piv.llm.application.model.AiDailyUsage;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiCallLogPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog.CallIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog.CallMetrics;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog.CallOutcome;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog.Outcome;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.RoutingReason;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** {@code routing_reason} de {@code ai_call_log}: el registro de uso toma de quien enruta por dónde salió la llamada. */
class GatewayUsageLogRoutingReasonTest {
  private final List<AiCallEntry> saved = new ArrayList<>();

  private GatewayUsageLog usageLog() {
    AiCallLogPort port = new AiCallLogPort() {
      @Override
      public void save(AiCallEntry entry) {
        saved.add(entry);
      }

      @Override
      public List<AiDailyUsage> successfulUsageSince(Instant since) {
        return List.of();
      }
    };
    return new GatewayUsageLog(null, new AiCallCostCalculator(new GatewayProperties(), (ar.edu.utn.frc.tup.piv.llm.application.port.out.AiModelPricePort) null,
            (ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderAvailabilityPort) null),
        AiCallLogWriter.synchronous(port), null);
  }

  private void record(GatewayUsageLog log) {
    var attribution = new AiCallAttribution(AiCallDomain.TUTOR, UUID.randomUUID(), UUID.randomUUID());
    log.record(new CallOutcome(new CallIdentity(ModelFunction.TUTOR, "fake", "m"),
        new CallMetrics(5, Outcome.OK, 10, 20, 1)), attribution);
  }

  @ParameterizedTest
  @EnumSource(RoutingReason.class)
  void theCallIsLoggedWithTheReasonItWasRoutedWith(RoutingReason reason) {
    var log = usageLog();

    RoutingReasonScope.with(reason, () -> {
      record(log);
      return null;
    });

    assertThat(saved).hasSize(1);
    assertThat(saved.get(0).call().routingReason()).isEqualTo(reason);
  }

  @Test
  void aCallOutsideAnyRoutingScopeIsLoggedWithoutReasonAndTheScopeDoesNotLeak() {
    var log = usageLog();
    RoutingReasonScope.with(RoutingReason.PERSONAL, () -> Stream.of(1).count());

    record(log);

    assertThat(RoutingReasonScope.current()).isEmpty();
    assertThat(saved.get(0).call().routingReason()).isNull();
  }
}

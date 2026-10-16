package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiModelPricePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PhysicalAttemptPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.EconomicTelemetry;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.GatewayPhysicalAccounting;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.test.util.ReflectionTestUtils;

/** Un rechazo anterior al worker debe devolver el permiso del breaker real. */
class GatewayEconomicAdmissionFailureTest {
  @Test
  void missingTraceReleasesHalfOpenPermissionAndRecordsOneDiagnosticWithoutRetry() {
    var trace = MDC.getCopyOfContextMap();
    MDC.clear();
    var meters = new SimpleMeterRegistry();
    try {
      var physical = mock(PhysicalAttemptPort.class);
      var prices = mock(AiModelPricePort.class);
      var usage = new GatewayUsageLog();
      var executor = new GatewayExecutor(new GatewayProperties(), new GatewayBudget(), usage,
          new GatewayPhysicalAccounting(physical, prices, new EconomicTelemetry(meters), true));
      var breakers = (ProviderBreakers) ReflectionTestUtils.getField(executor, "breakers");
      var breaker = breakers.of("synthetic");
      breaker.transitionToOpenState();
      breaker.transitionToHalfOpenState();
      var dispatched = new AtomicBoolean();
      var spec = new GatewayExecutor.Spec<>(new GatewayExecutor.Target(ModelFunction.EVALUATOR, "synthetic", "model"),
          new GatewayExecutor.Execution<>(0, Duration.ofSeconds(5), new GatewayExecutor.Callbacks<>(() -> {
            dispatched.set(true);
            return "unused";
          }, null, result -> { })),
          new GatewayExecutor.FailurePolicy("timeout", "failure", ModelTimeoutException::new, true));

      assertThatThrownBy(() -> executor.run(spec)).isInstanceOfSatisfying(EconomicFailure.class,
          failure -> assertThat(failure.reason()).isEqualTo(EconomicFailure.Reason.MISSING_CONFIGURATION));

      assertThat(dispatched).isFalse();
      verifyNoInteractions(physical, prices);
      assertThat(breaker.tryAcquirePermission()).isTrue();
      breaker.releasePermission();
      assertThat(usage.recent(10)).hasSize(1);
      assertThat(usage.recent(1).getFirst().outcome()).isEqualTo(GatewayUsageLog.Outcome.PROVIDER_ERROR);
    } finally {
      meters.close();
      if (trace == null) {
        MDC.clear();
      } else {
        MDC.setContextMap(trace);
      }
    }
  }
}

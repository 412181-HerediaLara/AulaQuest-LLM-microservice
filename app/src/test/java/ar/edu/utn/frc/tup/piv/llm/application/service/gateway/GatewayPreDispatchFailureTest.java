package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import static org.junit.jupiter.api.Assertions.*;

import ar.edu.utn.frc.tup.piv.llm.application.exception.SecretStoreUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import java.time.Duration;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class GatewayPreDispatchFailureTest {
  @Test
  void vaultFailureReleasesHalfOpenForBothProfilesWithoutAvailabilityFailure() {
    for (var function : new ModelFunction[] {ModelFunction.TUTOR, ModelFunction.EVALUATOR}) {
      check(function, () -> {
        ProviderDispatchScope.mark(ProviderDispatchScope.Stage.PREPARING);
        throw new ProviderException("SECRET_STORE_UNAVAILABLE", "safe",
            new SecretStoreUnavailableException(new IllegalStateException("synthetic")),
            ProviderFailure.of(ProviderFailureCategory.TRANSPORT_FAILURE));
      }, Duration.ofSeconds(2));
    }
  }

  @Test
  void timeoutDuringPreparationDoesNotTripTheProviderBreaker() {
    for (var function : new ModelFunction[] {ModelFunction.TUTOR, ModelFunction.EVALUATOR}) {
      check(function, () -> {
        ProviderDispatchScope.mark(ProviderDispatchScope.Stage.PREPARING);
        try {
          Thread.sleep(500);
        } catch (InterruptedException interrupted) {
          Thread.currentThread().interrupt();
        }
        return "late";
      }, Duration.ofMillis(100));
    }
  }

  private void check(ModelFunction function, Supplier<String> call, Duration timeout) {
    var executor = new GatewayExecutor(new GatewayProperties(), new GatewayBudget(), new GatewayUsageLog());
    var breakers = (ProviderBreakers) ReflectionTestUtils.getField(executor, "breakers");
    var breaker = breakers.of("synthetic");
    breaker.transitionToOpenState();
    breaker.transitionToHalfOpenState();
    var spec = new GatewayExecutor.Spec<>(new GatewayExecutor.Target(function, "synthetic", "model"),
        new GatewayExecutor.Execution<>(0, timeout, new GatewayExecutor.Callbacks<>(call, null, ignored -> { })),
        new GatewayExecutor.FailurePolicy("timeout", "failure", ModelTimeoutException::new, false));
    assertThrows(RuntimeException.class, () -> {
      if (function == ModelFunction.TUTOR) {
        executor.runTutor(spec, ignored -> { });
      } else {
        executor.run(spec);
      }
    });
    assertEquals(0, breaker.getMetrics().getNumberOfFailedCalls());
    assertTrue(breaker.tryAcquirePermission());
    breaker.releasePermission();
  }
}

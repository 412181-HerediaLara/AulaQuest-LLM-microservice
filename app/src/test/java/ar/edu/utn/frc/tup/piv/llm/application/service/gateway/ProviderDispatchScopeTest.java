package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import static org.junit.jupiter.api.Assertions.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

class ProviderDispatchScopeTest {
  @Test
  void lateWorkersCannotChangeTheFollowingAttemptAndScopesRestoreOnFailure() {
    var attempt = new ProviderDispatchScope.Attempt();
    var first = attempt.start();
    AtomicReference<Supplier<String>> captured = new AtomicReference<>();
    ProviderDispatchScope.with(first, () -> {
      captured.set(ProviderDispatchScope.propagate(() -> {
        ProviderDispatchScope.mark(ProviderDispatchScope.Stage.ENTERED);
        return "late";
      }));
      return null;
    });
    var second = attempt.start();
    ProviderDispatchScope.with(second, () -> {
      ProviderDispatchScope.mark(ProviderDispatchScope.Stage.PREPARING);
      assertEquals("late", captured.get().get());
      assertTrue(attempt.preparing());
      assertThrows(IllegalStateException.class, () -> ProviderDispatchScope.with(first, () -> {
        throw new IllegalStateException("synthetic");
      }));
      ProviderDispatchScope.mark(ProviderDispatchScope.Stage.ENTERED);
      return null;
    });
    assertFalse(attempt.preparing());
    ProviderDispatchScope.mark(ProviderDispatchScope.Stage.PREPARING);
    assertFalse(attempt.preparing());
  }
}

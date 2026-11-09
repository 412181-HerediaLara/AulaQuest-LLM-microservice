package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;

/** The timed call to the provider runs in another thread: it keeps the
 * caller's organization, so M3 does not reject the organization's own key. */
class AiCallScopeOrganizationTest {
  private final OrganizationScopeContext organizations = new OrganizationScopeContext();

  @Test
  void theWorkerThreadSeesTheCallersOrganization() throws Exception {
    UUID tup = UUID.randomUUID();
    try (var executor = Executors.newVirtualThreadPerTaskExecutor();
        var ignored = organizations.bindOrganization(tup)) {
      var seen = CompletableFuture.supplyAsync(
          AiCallScope.propagate(organizations::organizationId), executor).get();
      assertThat(seen).contains(tup);
    }
  }

  @Test
  void withoutOrganizationTheWorkerThreadHasNone() throws Exception {
    try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
      Optional<UUID> seen = CompletableFuture.supplyAsync(
          AiCallScope.propagate(organizations::organizationId), executor).get();
      assertThat(seen).isEmpty();
    }
  }
}

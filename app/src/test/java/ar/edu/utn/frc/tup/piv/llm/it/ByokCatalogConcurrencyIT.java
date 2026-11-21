package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokProviderPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokProviderPort.NewProvider;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.ByokProviderService;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.ByokProviderService.NewModel;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.ByokProviderService.ProviderDraft;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Altas simultáneas del catálogo BYOK contra Postgres, sin transacción de test: el bloqueo
 * por organización hace que el último cupo y un mismo modelo los gane una sola alta. */
class ByokCatalogConcurrencyIT extends AbstractIntegrationIT {
  private static final String HOST_URL = "https://llm.example.org/v1";

  @Autowired private ByokProviderService service;
  @Autowired private ByokProviderPort providers;

  private final UUID organization = UUID.randomUUID();
  private final UUID actor = UUID.randomUUID();

  @AfterEach
  void clean() {
    jdbc.update("delete from llm.byok_enabled_model where organization_id = ?", organization);
    jdbc.update("delete from llm.model_deployments where organization_id = ?", organization);
    jdbc.update("delete from llm.byok_provider where organization_id = ?", organization);
  }

  /** Corre las dos tareas a la vez y devuelve cuántas terminaron con 4xx. */
  private int rejectedOf(List<Callable<Object>> tasks) throws Exception {
    CyclicBarrier start = new CyclicBarrier(tasks.size());
    ExecutorService pool = Executors.newFixedThreadPool(tasks.size());
    try {
      List<Future<Object>> futures = new ArrayList<>();
      for (Callable<Object> task : tasks) {
        futures.add(pool.submit(() -> {
          start.await();
          return task.call();
        }));
      }
      int rejected = 0;
      for (Future<Object> future : futures) {
        try {
          future.get();
        } catch (java.util.concurrent.ExecutionException failure) {
          assertThat(failure.getCause()).isInstanceOf(CodedException.class);
          rejected++;
        }
      }
      return rejected;
    } finally {
      pool.shutdownNow();
    }
  }

  @Test
  void twoCreationsOfTheLastProviderSlotLetOnlyOnePass() throws Exception {
    for (int i = 0; i < 49; i++) {
      providers.create(organization, new NewProvider(null, "seed-" + i, "Seed " + i,
          "https://seed" + i + ".example.org/v1", null), actor, Instant.now());
    }

    int rejected = rejectedOf(List.of(
        () -> service.createProvider(organization, null, new ProviderDraft(null, "A", "https://a.example.org/v1"), actor),
        () -> service.createProvider(organization, null, new ProviderDraft(null, "B", "https://b.example.org/v1"), actor)));

    assertThat(rejected).isEqualTo(1);
    assertThat(providers.countOrganization(organization)).isEqualTo(50);
  }

  @Test
  void twoCreationsOfTheSameModelLetOnlyOnePass() throws Exception {
    var provider = service.createProvider(organization, null, new ProviderDraft(null, "A", HOST_URL), actor);

    int rejected = rejectedOf(List.of(
        () -> service.addModel(organization, null, new NewModel(provider.provider(), "same-model", true), actor),
        () -> service.addModel(organization, null, new NewModel(provider.provider(), "same-model", true), actor)));

    assertThat(rejected).isEqualTo(1);
    assertThat(jdbc.queryForObject("select count(*) from llm.model_deployments where organization_id = ?"
        + " and model_id = 'same-model' and state = 'ENABLED'", Integer.class, organization)).isEqualTo(1);
  }

  @Test
  void twoProvidersOfTheSameHostWithDifferentUrlsLetOnlyOnePass() throws Exception {
    int rejected = rejectedOf(List.of(
        () -> service.createProvider(organization, null, new ProviderDraft(null, "A", HOST_URL), actor),
        () -> service.createProvider(organization, null, new ProviderDraft(null, "B", "https://llm.example.org/v2"),
            actor)));

    assertThat(rejected).isEqualTo(1);
  }
}

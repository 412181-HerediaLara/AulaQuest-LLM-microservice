package ar.edu.utn.frc.tup.piv.llm.configuration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.DeploymentEmbeddingAdapter;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.FakeEmbeddingAdapter;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.ProviderInvocationGateway;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingPort;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** Cablea los mismos componentes que la app (perfiles incluidos) para probar
 * qué {@link EmbeddingPort} queda activo en cada perfil y que fuera de dev/test
 * el arranque nunca termina con embeddings falsos. */
class EmbeddingPortProductionGuardTest {
  /** Mismas clases que escanea la app; los colaboradores de infraestructura van mockeados. */
  private final ApplicationContextRunner app =
      new ApplicationContextRunner()
          .withUserConfiguration(
              FakeEmbeddingAdapter.class,
              DeploymentEmbeddingAdapter.class,
              EmbeddingPortProductionGuard.class)
          .withBean(ProviderCredentialRepository.class, () -> mock(ProviderCredentialRepository.class))
          .withBean(ProviderInvocationGateway.class, () -> mock(ProviderInvocationGateway.class));

  @Test
  void productionProfileStartsWithTheDeploymentAdapterAndWithoutTheFake() {
    app.run(context -> {
      assertThat(context).hasNotFailed();
      assertThat(context).doesNotHaveBean(FakeEmbeddingAdapter.class);
      assertThat(context.getBean(EmbeddingPort.class)).isInstanceOf(DeploymentEmbeddingAdapter.class);
    });
  }

  @Test
  void testAndDevProfilesKeepTheFakeAndSkipTheGuard() {
    for (String profile : new String[] {"test", "dev"}) {
      app.withPropertyValues("spring.profiles.active=" + profile)
          .run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(FakeEmbeddingAdapter.class);
            assertThat(context).doesNotHaveBean(EmbeddingPortProductionGuard.class);
          });
    }
  }

  @Test
  void productionProfileWithoutARealAdapterFailsWithAClearMessage() {
    new ApplicationContextRunner()
        .withUserConfiguration(FakeEmbeddingAdapter.class, EmbeddingPortProductionGuard.class)
        .run(context -> assertThat(context)
            .hasFailed()
            .getFailure()
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("No hay un EmbeddingPort configurado"));
  }

  @Test
  void productionProfileRefusesTheFakeEvenIfItIsRegisteredByHand() {
    new ApplicationContextRunner()
        .withUserConfiguration(EmbeddingPortProductionGuard.class)
        .withBean(EmbeddingPort.class, FakeEmbeddingAdapter::new)
        .run(context -> assertThat(context)
            .hasFailed()
            .getFailure()
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("solo se admite con los perfiles dev/test"));
  }
}

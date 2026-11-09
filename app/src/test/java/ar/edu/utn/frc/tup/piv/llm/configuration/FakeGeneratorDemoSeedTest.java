package ar.edu.utn.frc.tup.piv.llm.configuration;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.EncryptedSecretService;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.FunctionModelConfigRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.provider.fake.FakeProviderAdapter;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;

class FakeGeneratorDemoSeedTest {
  private static final UUID ORGANIZATION = UUID.fromString("a0000000-0000-4000-8000-000000000001");


  @SuppressWarnings("unchecked")
  private static ObjectProvider<FakeFunctionDefaultsSeed> provider(FakeFunctionDefaultsSeed seed) {
    ObjectProvider<FakeFunctionDefaultsSeed> provider = mock(ObjectProvider.class);
    when(provider.getIfAvailable()).thenReturn(seed);
    return provider;
  }

  @Test
  void seedsTheFakeGeneratorModel() {
    var defaults = mock(FakeFunctionDefaultsSeed.class);

    new FakeGeneratorDemoSeed(provider(defaults)).run(null);

    verify(defaults).seedIfMissing(ModelFunction.GENERATOR, FakeProviderAdapter.GENERATOR_MODEL_ID);
  }

  @Test
  void doesNothingWhenTheFakeProviderIsNotEnabled() {
    new FakeGeneratorDemoSeed(provider(null)).run(null);
  }

  @Test
  void neverOverridesAnExistingAssignment() {
    var jdbc = mock(JdbcTemplate.class);
    var configs = mock(FunctionModelConfigRepository.class);
    when(configs.find(ModelFunction.GENERATOR))
        .thenReturn(Optional.of(new FunctionModelConfigRepository.Config(UUID.randomUUID(), true)));
    var defaults = new FakeFunctionDefaultsSeed(jdbc, configs, mock(EncryptedSecretService.class), new OrganizationScopeContext(), ORGANIZATION);

    new FakeGeneratorDemoSeed(provider(defaults)).run(null);

    verify(configs, never()).upsert(any(), any(), any());
  }

  @Test
  void assignsTheFakeGeneratorWhenThereIsNone() {
    var jdbc = mock(JdbcTemplate.class);
    var configs = mock(FunctionModelConfigRepository.class);
    var crypto = mock(EncryptedSecretService.class);
    when(configs.find(ModelFunction.GENERATOR)).thenReturn(Optional.empty());
    when(crypto.encrypt("{}"))
        .thenReturn(new EncryptedSecretService.EncryptedSecret(new byte[] {1}, new byte[] {2}));
    var defaults = new FakeFunctionDefaultsSeed(jdbc, configs, crypto, new OrganizationScopeContext(), ORGANIZATION);

    new FakeGeneratorDemoSeed(provider(defaults)).run(null);

    verify(configs).upsert(org.mockito.ArgumentMatchers.eq(ModelFunction.GENERATOR), any(), any());
  }
}

package ar.edu.utn.frc.tup.piv.llm.configuration;

import ar.edu.utn.frc.tup.piv.llm.application.service.generator.GenerationJobsEnabled;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.provider.fake.FakeProviderAdapter;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * Con {@code producer=demo}, asigna el modelo fake a la función GENERATOR si
 * todavía no tiene asignación; nunca pisa una existente (el productor demo la
 * rechaza al generar). Reusa la siembra de {@link FakeFunctionDefaultsSeed},
 * que solo existe con el proveedor fake habilitado.
 */
@Component
@Profile({"dev", "test"})
@GenerationJobsEnabled
@ConditionalOnProperty(prefix = "llm.generator.jobs", name = "producer", havingValue = "demo")
public class FakeGeneratorDemoSeed implements ApplicationRunner {

  /** Siembra de funciones fake; ausente sin el proveedor fake. */
  private final ObjectProvider<FakeFunctionDefaultsSeed> seed;

  /** @param seedParam siembra de funciones fake, si está habilitada */
  public FakeGeneratorDemoSeed(ObjectProvider<FakeFunctionDefaultsSeed> seedParam) {
    this.seed = seedParam;
  }

  /** @param args argumentos de arranque (no se usan) */
  @Override
  public void run(ApplicationArguments args) {
    FakeFunctionDefaultsSeed defaults = seed.getIfAvailable();
    if (defaults != null) {
      defaults.seedIfMissing(ModelFunction.GENERATOR, FakeProviderAdapter.GENERATOR_MODEL_ID);
    }
  }
}

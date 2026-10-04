package ar.edu.utn.frc.tup.piv.llm.configuration;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagSupportSettingsRepository;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** Con el proveedor fake, los embeddings de textos distintos dan similitud
 * cercana a 0: cualquier umbral calibrado haría que el laboratorio y los tests
 * se abstengan siempre. En dev/test asegura el umbral -1 (todo fragmento
 * recuperado cuenta) solo si ningún ADMIN editó la configuración: nunca pisa un
 * valor elegido a mano, mismo criterio que {@link FakeFunctionDefaultsSeed}.
 * Hoy coincide con el default de V56; protege el lab si ese default cambia. */
@Component
@Profile({"dev", "test"})
@ConditionalOnProperty(prefix = "llm.provider.fake", name = "enabled", havingValue = "true")
public class RagSupportLabDefaultsSeed implements ApplicationRunner {
  /** Umbral mínimo posible de similitud coseno. */
  static final double LAB_MIN_SCORE = -1.0;

  /** Configuración de respaldo del RAG. */
  private final RagSupportSettingsRepository settings;

  /** @param settingsParam configuración de respaldo del RAG */
  public RagSupportLabDefaultsSeed(RagSupportSettingsRepository settingsParam) {
    this.settings = settingsParam;
  }

  /** @param args argumentos de arranque (no se usan) */
  @Override
  public void run(ApplicationArguments args) {
    settings.lowerThresholdIfNeverEdited(LAB_MIN_SCORE);
  }
}

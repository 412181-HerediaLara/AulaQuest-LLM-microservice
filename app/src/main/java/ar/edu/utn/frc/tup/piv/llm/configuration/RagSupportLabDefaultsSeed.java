package ar.edu.utn.frc.tup.piv.llm.configuration;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagSupportSettingsRepository;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** Con el proveedor fake los embeddings dan similitud cercana a 0: un umbral
 * calibrado haría que el laboratorio y los tests se abstengan siempre. En
 * dev/test asegura min_score = -1 y min_chunks = 1 (solo si ningún ADMIN editó
 * la configuración: nunca pisa un valor elegido a mano, mismo criterio que
 * {@link FakeFunctionDefaultsSeed}). Tras V145 el default de fábrica es
 * 0.818 / 8 / 2; este seed lo vuelve permisivo. */
@Component
@Profile({"dev", "test"})
@ConditionalOnProperty(prefix = "llm.provider.fake", name = "enabled", havingValue = "true")
public class RagSupportLabDefaultsSeed implements ApplicationRunner {
  /** Umbral mínimo posible de similitud coseno. */
  static final double LAB_MIN_SCORE = -1.0;

  /** Fragmentos mínimos que exige el laboratorio (bastan los recuperados). */
  static final int LAB_MIN_CHUNKS = 1;

  /** Configuración de respaldo del RAG. */
  private final RagSupportSettingsRepository settings;

  /** Organización de lo sembrado: {@code DEV_ORGANIZATION_ID}, sin default. */
  private final UUID organizationId;

  /**
   * @param settingsParam configuración de respaldo del RAG
   * @param organizationIdParam organización de lo sembrado
   */
  public RagSupportLabDefaultsSeed(RagSupportSettingsRepository settingsParam,
      @Value("${DEV_ORGANIZATION_ID}") UUID organizationIdParam) {
    this.settings = settingsParam;
    this.organizationId = organizationIdParam;
  }

  /** @param args argumentos de arranque (no se usan) */
  @Override
  public void run(ApplicationArguments args) {
    settings.lowerThresholdIfNeverEdited(organizationId, LAB_MIN_SCORE, LAB_MIN_CHUNKS);
  }
}

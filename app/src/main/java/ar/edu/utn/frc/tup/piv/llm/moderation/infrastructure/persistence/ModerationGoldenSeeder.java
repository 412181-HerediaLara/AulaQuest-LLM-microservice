package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.persistence;

import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.ModerationGoldenService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** Siembra la v1 del golden versionado (MOD-H12) después de que
 * {@link ModerationCorpusSeeder} cargó los casos. Es idempotente. */
@Component
@Profile({"dev", "demo", "workbench", "test"})
@Order(ModerationGoldenSeeder.AFTER_CORPUS_SEED)
public class ModerationGoldenSeeder implements ApplicationRunner {

  /** Orden de arranque: el corpus se siembra con {@code Order(1)}. */
  static final int AFTER_CORPUS_SEED = 2;

  /** Registro de arranque. */
  private static final Logger LOG = LoggerFactory.getLogger(ModerationGoldenSeeder.class);

  /** Casos de uso del golden. */
  private final ModerationGoldenService service;

  /** @param serviceParam casos de uso del golden */
  public ModerationGoldenSeeder(ModerationGoldenService serviceParam) {
    this.service = serviceParam;
  }

  /** Siembra al arrancar.
   * @param args argumentos de arranque (no se usan) */
  @Override
  public void run(ApplicationArguments args) {
    if (OrganizationScopeContext.current().isEmpty()) {
      LOG.info("Moderation golden seed skipped: no organization in scope");
      return;
    }
    LOG.info("Moderation golden seed v1 created: {}", service.seedIfEmpty());
  }
}

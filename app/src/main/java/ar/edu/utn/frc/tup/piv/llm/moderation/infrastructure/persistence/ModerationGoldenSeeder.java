package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.persistence;

import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.ModerationGoldenService;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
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

  /** Contexto de organización. */
  private final OrganizationScopeContext organizations;

  /** Organización sembrada: {@code DEV_ORGANIZATION_ID}, sin default. */
  private final UUID seedOrganization;

  /** @param serviceParam casos de uso del golden
   * @param organizationsParam contexto de organización
   * @param seedOrganizationParam organización que recibe la semilla */
  public ModerationGoldenSeeder(ModerationGoldenService serviceParam, OrganizationScopeContext organizationsParam,
      @Value("${DEV_ORGANIZATION_ID}") UUID seedOrganizationParam) {
    this.service = serviceParam;
    this.organizations = organizationsParam;
    this.seedOrganization = seedOrganizationParam;
  }

  /** Siembra al arrancar.
   * @param args argumentos de arranque (no se usan) */
  @Override
  public void run(ApplicationArguments args) {
    try (var ignored = organizations.bindOrganization(seedOrganization)) {
      LOG.info("Moderation golden seed v1 created: {}", service.seedIfEmpty());
    }
  }
}

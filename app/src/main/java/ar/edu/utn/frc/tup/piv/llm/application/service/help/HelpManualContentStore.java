package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpFeatureRoutePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpManualChunkRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudience;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManualChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpTitleKey;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Guarda los fragmentos y las rutas de un manual al activarlo. */
@Component
public class HelpManualContentStore {

  /** Repositorio de fragmentos. */
  private final HelpManualChunkRepositoryPort chunkRepository;

  /** Repositorio de rutas. */
  private final HelpFeatureRoutePort routes;

  /**
   * Constructor.
   *
   * @param chunkRepositoryParam repositorio de fragmentos
   * @param routesParam repositorio de rutas
   */
  public HelpManualContentStore(
      HelpManualChunkRepositoryPort chunkRepositoryParam, HelpFeatureRoutePort routesParam) {
    this.chunkRepository = chunkRepositoryParam;
    this.routes = routesParam;
  }

  /**
   * Guarda los fragmentos del manual.
   *
   * @param chunks fragmentos
   */
  public void saveChunks(List<HelpManualChunk> chunks) {
    chunkRepository.saveAll(chunks);
  }

  /**
   * Guarda las rutas del manual que aún no tienen una cargada.
   * Las ya guardadas (por API) no se pisan.
   *
   * @param audience audiencia del manual
   * @param features guías leídas
   * @param userId usuario que sube el manual
   */
  public void upsertRoutes(HelpAudience audience, List<HelpParsedFeature> features, UUID userId) {
    List<HelpFeatureRoutePort.Stored> entries = new ArrayList<>();
    for (HelpParsedFeature feature : features) {
      if (feature.route() != null && !feature.route().isBlank()) {
        String key = HelpTitleKey.of(feature.featureTitle());
        if (routes.findByTitleKey(audience, key).isPresent()) {
          continue;
        }
        entries.add(new HelpFeatureRoutePort.Stored(
            key, feature.featureTitle(), feature.featureNumber(), feature.route()));
      }
    }
    if (!entries.isEmpty()) {
      routes.upsertAll(audience, entries, userId);
    }
  }
}

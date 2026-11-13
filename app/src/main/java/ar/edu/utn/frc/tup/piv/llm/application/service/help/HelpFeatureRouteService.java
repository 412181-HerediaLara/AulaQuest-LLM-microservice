package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpFeatureRoutePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpManualChunkRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpManualRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAppRoute;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudience;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpFeatureNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpFeatureRef;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpInvalidRouteException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManualConflictException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManual;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManualNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpTitleKey;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;

/**
 * Gestión de la ruta de pantalla de cada guía. Los manuales son de
 * alcance plataforma: siempre se usa el manual activo global.
 */
@Service
public class HelpFeatureRouteService {

  /** Registro de rutas huérfanas. */
  private static final Logger LOG = LoggerFactory.getLogger(HelpFeatureRouteService.class);

  /** Puerto de rutas. */
  private final HelpFeatureRoutePort routes;

  /** Puerto de manuales. */
  private final HelpManualRepositoryPort manuals;

  /** Puerto de fragmentos. */
  private final HelpManualChunkRepositoryPort chunks;

  /**
   * @param routesParam puerto de rutas
   * @param manualsParam puerto de manuales
   * @param chunksParam puerto de fragmentos
   */
  public HelpFeatureRouteService(
      HelpFeatureRoutePort routesParam, HelpManualRepositoryPort manualsParam,
      HelpManualChunkRepositoryPort chunksParam) {
    this.routes = routesParam;
    this.manuals = manualsParam;
    this.chunks = chunksParam;
  }

  /**
   * Una fila del lote de guardado.
   *
   * @param featureNumber número de la guía
   * @param route ruta, o null/vacía para borrarla
   */
  public record Entry(String featureNumber, String route) {
  }

  /**
   * @param featureNumber número de la guía
   * @param featureTitle título de la guía
   * @param route ruta, o null
   */
  public record Item(String featureNumber, String featureTitle, String route) {
  }

  /**
   * @param featureTitle título guardado
   * @param route ruta guardada
   */
  public record Orphan(String featureTitle, String route) {
  }

  /**
   * Pedido de página, con número desde cero.
   *
   * @param page número de página
   * @param size filas por página
   */
  public record Paging(int page, int size) {
  }

  /**
   * @param number página devuelta, desde cero
   * @param size filas por página
   * @param totalItems filas totales
   * @param totalPages páginas totales
   */
  public record PageInfo(int number, int size, int totalItems, int totalPages) {
  }

  /**
   * @param audience audiencia
   * @param manualVersion versión del manual activo
   * @param items guías del manual activo
   * @param orphans rutas cuyo título ya no está en el manual
   * @param itemsPage datos de la página de guías, o null si no se paginó
   * @param orphansPage datos de la página de huérfanas, o null si no se paginó
   */
  public record Listing(HelpAudience audience, int manualVersion, List<Item> items, List<Orphan> orphans,
      PageInfo itemsPage, PageInfo orphansPage) {

    /** Listado completo, sin paginar.
     * @param audienceParam audiencia
     * @param versionParam versión del manual activo
     * @param itemsParam guías del manual activo
     * @param orphansParam rutas cuyo título ya no está en el manual
     */
    public Listing(HelpAudience audienceParam, int versionParam, List<Item> itemsParam,
        List<Orphan> orphansParam) {
      this(audienceParam, versionParam, itemsParam, orphansParam, null, null);
    }
  }

  /**
   * @param audience audiencia
   * @return guías del manual activo con su ruta y las rutas huérfanas
   */
  @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
  public Listing list(HelpAudience audience) {
    return list(audience, null, null);
  }

  /**
   * Listado paginado en el servidor; una página null no pagina esa tabla.
   *
   * @param audience audiencia
   * @param itemsPaging página de guías, o null
   * @param orphansPaging página de huérfanas, o null
   * @return guías y huérfanas con los datos de cada página pedida
   */
  @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
  public Listing list(HelpAudience audience, Paging itemsPaging, Paging orphansPaging) {
    HelpManual manual = activeManual(audience);
    List<HelpFeatureRef> features = chunks.listFeatures(audience, null, null);
    Map<String, HelpFeatureRoutePort.Stored> stored = new LinkedHashMap<>();
    routes.findAll(audience).forEach(entry -> stored.put(entry.titleKey(), entry));
    List<Item> items = features.stream().map(ref -> {
      HelpFeatureRoutePort.Stored found = stored.get(HelpTitleKey.of(ref.featureTitle()));
      return new Item(ref.featureNumber(), ref.featureTitle(), found == null ? null : found.route());
    }).toList();
    Set<String> present = features.stream().map(ref -> HelpTitleKey.of(ref.featureTitle()))
        .collect(Collectors.toSet());
    List<Orphan> orphans = stored.values().stream().filter(entry -> !present.contains(entry.titleKey()))
        .map(entry -> {
          LOG.debug("Ruta huérfana: audiencia={} titulo={}", audience, entry.featureTitle());
          return new Orphan(entry.featureTitle(), entry.route());
        }).toList();
    return new Listing(audience, manual.version(), slice(items, itemsPaging), slice(orphans, orphansPaging),
        info(items.size(), itemsPaging), info(orphans.size(), orphansPaging));
  }

  private static <T> List<T> slice(List<T> rows, Paging paging) {
    if (paging == null) {
      return rows;
    }
    long from = (long) paging.page() * paging.size();
    if (from >= rows.size()) {
      return List.of();
    }
    return rows.subList((int) from, (int) Math.min(rows.size(), from + paging.size()));
  }

  private static PageInfo info(int total, Paging paging) {
    if (paging == null) {
      return null;
    }
    return new PageInfo(paging.page(), paging.size(), total, (total + paging.size() - 1) / paging.size());
  }

  /** Upsert por lote, todo o nada; lo que no viene en el lote no se toca.
   * @param audience audiencia
   * @param entries filas a guardar
   * @param version versión del manual que vio el cliente
   * @param userId quien cambia las rutas
   * @return listado resultante
   */
  @Transactional(isolation = Isolation.REPEATABLE_READ)
  public Listing save(HelpAudience audience, List<Entry> entries, UUID userId, int version) {
    requireVersion(audience, version);
    Map<String, HelpFeatureRef> byNumber = new LinkedHashMap<>();
    Set<String> titles = new HashSet<>();
    // Un manual cargado antes de exigir títulos únicos puede repetirlos:
    // solo se rechazan las filas del lote que caen en un título repetido.
    Set<String> repeatedTitles = new HashSet<>();
    chunks.listFeatures(audience, null, null).forEach(ref -> {
      if (!titles.add(HelpTitleKey.of(ref.featureTitle()))) {
        repeatedTitles.add(HelpTitleKey.of(ref.featureTitle()));
      }
      byNumber.put(ref.featureNumber(), ref);
    });
    List<String> unknown = entries.stream().map(Entry::featureNumber)
        .filter(number -> !byNumber.containsKey(number)).distinct().toList();
    if (!unknown.isEmpty()) {
      throw new HelpInvalidRouteException("Guías inexistentes en el manual activo: " + String.join(", ", unknown));
    }
    Set<String> seenNumbers = new HashSet<>();
    List<HelpFeatureRoutePort.Stored> upserts = new ArrayList<>();
    List<String> deletes = new ArrayList<>();
    for (Entry entry : entries) {
      if (!seenNumbers.add(entry.featureNumber())) {
        throw new HelpInvalidRouteException("Guía repetida en el lote: " + entry.featureNumber());
      }
      HelpFeatureRef ref = byNumber.get(entry.featureNumber());
      String key = HelpTitleKey.of(ref.featureTitle());
      if (repeatedTitles.contains(key)) {
        throw new HelpInvalidRouteException("Título repetido en el manual: " + ref.featureTitle()
            + ". Volvé a subir el manual con títulos únicos para cargar su ruta.");
      }
      if (entry.route() == null || entry.route().isBlank()) {
        deletes.add(key);
      } else {
        upserts.add(new HelpFeatureRoutePort.Stored(
            key, ref.featureTitle(), ref.featureNumber(), new HelpAppRoute(entry.route()).value()));
      }
    }
    routes.upsertAll(audience, upserts, userId);
    deletes.forEach(key -> routes.delete(audience, key));
    return list(audience);
  }

  /**
   * @param audience audiencia
   * @param version versión del manual que vio el cliente
   * @param featureNumber número de la guía del manual activo
   */
  @Transactional(isolation = Isolation.REPEATABLE_READ)
  public void delete(HelpAudience audience, String featureNumber, int version) {
    requireVersion(audience, version);
    HelpFeatureRef ref = chunks.listFeatures(audience, null, null).stream()
        .filter(candidate -> candidate.featureNumber().equals(featureNumber)).findFirst()
        .orElseThrow(() -> new HelpFeatureNotFoundException(featureNumber));
    routes.delete(audience, HelpTitleKey.of(ref.featureTitle()));
  }

  /** Borra una ruta guardada por su título, incluso si la guía ya no existe.
   * @param audience audiencia de la guía
   * @param title título de la guía; sin ruta guardada falla con 404
   */
  @Transactional
  public void deleteByTitle(HelpAudience audience, String title) {
    if (routes.delete(audience, HelpTitleKey.of(title)) == 0) {
      throw new HelpFeatureNotFoundException(title);
    }
  }

  private void requireVersion(HelpAudience audience, int version) {
    if (activeManual(audience).version() != version) {
      throw new HelpManualConflictException("El manual cambió. Recargá las guías antes de guardar.");
    }
  }

  private HelpManual activeManual(HelpAudience audience) {
    return manuals.findActiveSummary(audience, null)
        .orElseThrow(() -> new HelpManualNotFoundException("No hay manual activo para la audiencia " + audience.name()));
  }
}

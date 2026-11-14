package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpFeatureRoutePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpManualChunkRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpManualRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpStepImagePort;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudience;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpBlockType;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpFeatureNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpFeatureRef;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManual;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManualChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpStepDetail;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpTitleKey;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Lectura del manual activo para el Centro de ayuda: índice y detalle.
 * Solo lectura: sin RAG, sin embeddings y sin modelo.
 */
@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class HelpFeatureQueryService {

  /** Registro de referencias descartadas. */
  private static final Logger LOG = LoggerFactory.getLogger(HelpFeatureQueryService.class);

  /** Puerto de manuales. */
  private final HelpManualRepositoryPort manuals;

  /** Puerto de fragmentos. */
  private final HelpManualChunkRepositoryPort chunks;

  /** Puerto de rutas de pantalla. */
  private final HelpFeatureRoutePort routes;

  /** Puerto de detalles de pasos (imágenes y negritas); null si no está disponible. */
  private final HelpStepImagePort stepImages;

  /**
   * @param manualsParam puerto de manuales
   * @param chunksParam puerto de fragmentos
   * @param routesParam puerto de rutas de pantalla
   */
  public HelpFeatureQueryService(
      HelpManualRepositoryPort manualsParam, HelpManualChunkRepositoryPort chunksParam,
      HelpFeatureRoutePort routesParam) {
    this(manualsParam, chunksParam, routesParam, null);
  }

  /**
   * @param manualsParam puerto de manuales
   * @param chunksParam puerto de fragmentos
   * @param routesParam puerto de rutas de pantalla
   * @param stepImagesParam puerto de detalles de pasos
   */
  @Autowired
  public HelpFeatureQueryService(
      HelpManualRepositoryPort manualsParam, HelpManualChunkRepositoryPort chunksParam,
      HelpFeatureRoutePort routesParam, HelpStepImagePort stepImagesParam) {
    this.manuals = manualsParam;
    this.chunks = chunksParam;
    this.routes = routesParam;
    this.stepImages = stepImagesParam;
  }

  /**
   * Índice de funcionalidades del manual activo.
   *
   * @param audience audiencia del llamador
   * @param organizationId organización del llamador
   * @return índice; sin manual activo, vacío
   */
  public HelpFeatureIndex index(HelpAudience audience, UUID organizationId) {
    Optional<HelpManual> manual = manuals.findActiveSummary(audience, organizationId);
    if (manual.isEmpty()) {
      return new HelpFeatureIndex(null, List.of());
    }
    Map<String, String> logic = chunks.listFeaturePurposes(audience, organizationId);
    Map<Integer, List<HelpFeatureRef>> byGroup =
        chunks.listFeatures(audience, organizationId, null).stream()
            .collect(Collectors.groupingBy(HelpFeatureRef::groupNumber,
                LinkedHashMap::new, Collectors.toList()));
    List<HelpFeatureIndex.Group> groups = byGroup.values().stream()
        .map(refs -> new HelpFeatureIndex.Group(refs.get(0).groupNumber(), refs.get(0).groupTitle(),
            refs.stream().map(ref -> new HelpFeatureIndex.Feature(ref.featureNumber(), ref.featureTitle(),
                purposeOf(logic.get(ref.featureNumber())))).toList()))
        .toList();
    return new HelpFeatureIndex(info(manual.get()), groups);
  }

  /**
   * Detalle de una guía; falla con HelpFeatureNotFoundException si no existe.
   * @param audience audiencia del llamador
   * @param organizationId organización del llamador
   * @param featureNumber clave de la guía (ej. 12.3)
   * @return detalle con apartados, ubicación y guías relacionadas
   */
  public HelpFeatureDetail detail(HelpAudience audience, UUID organizationId, String featureNumber) {
    HelpManual manual = manuals.findActiveSummary(audience, organizationId)
        .orElseThrow(() -> new HelpFeatureNotFoundException(featureNumber));
    List<HelpManualChunk> blocks = chunks.findFeatureBlocks(audience, organizationId, featureNumber);
    if (blocks.isEmpty()) {
      throw new HelpFeatureNotFoundException(featureNumber);
    }
    HelpManualChunk first = blocks.get(0);
    HelpManualChunk purposeSource = blocks.stream()
        .filter(chunk -> chunk.section().blockType() == HelpBlockType.LOGICA).findFirst().orElse(first);
    List<HelpStepDetail> details =
        stepImages == null ? List.of() : stepImages.findByFeature(first.manualId(), featureNumber);
    List<HelpFeatureDetail.Block> detailBlocks = blocks.stream().map(chunk -> block(chunk, details))
        .filter(block -> !block.items().isEmpty()).toList();
    List<String> location = blocks.stream()
        .filter(chunk -> chunk.section().blockType() == HelpBlockType.UBICACION).findFirst()
        .map(chunk -> HelpBlockItems.location(HelpBlockItems.parse(HelpBlockType.UBICACION, chunk.content())))
        .orElse(List.of());
    return new HelpFeatureDetail(
        featureNumber, first.section().featureTitle(),
        routes.findByTitleKey(audience, HelpTitleKey.of(first.section().featureTitle())).orElse(null),
        HelpBlockItems.purpose(purposeSource.section().blockType(), purposeSource.content()),
        new HelpFeatureDetail.Group(first.section().groupNumber(), first.section().groupTitle()),
        info(manual), location, detailBlocks,
        references(audience, organizationId, featureNumber, blocks));
  }

  private HelpFeatureDetail.Block block(HelpManualChunk chunk, List<HelpStepDetail> details) {
    HelpBlockType type = chunk.section().blockType();
    List<HelpItem> items = withStepDetails(type, HelpBlockItems.parse(type, chunk.content()), details);
    return new HelpFeatureDetail.Block(
        type, chunk.pageNumber(), type == HelpBlockType.LOGICA ? HelpBlockItems.withoutPurpose(items) : items);
  }

  // Cada paso suma su imagen y su texto con negrita; el orden lo da HelpStepOrder.
  private static List<HelpItem> withStepDetails(
      HelpBlockType type, List<HelpItem> items, List<HelpStepDetail> details) {
    Map<HelpItem, HelpItem> replacements = new IdentityHashMap<>();
    List<HelpItem> steps = HelpStepOrder.steps(type, items);
    for (int index = 0; index < steps.size(); index++) {
      HelpItem step = steps.get(index);
      int position = index;
      details.stream().filter(detail -> detail.blockType() == type && detail.stepIndex() == position).findFirst()
          .ifPresent(detail -> replacements.put(step, withDetail(step, detail)));
    }
    return replacements.isEmpty() ? items : replace(items, replacements);
  }

  private static HelpItem withDetail(HelpItem step, HelpStepDetail detail) {
    return new HelpItem(step.label(), step.text(), step.children(), detail.richText(), detail.image());
  }

  private static List<HelpItem> replace(List<HelpItem> items, Map<HelpItem, HelpItem> replacements) {
    return items.stream().map(item -> {
      HelpItem current = replacements.getOrDefault(item, item);
      return item.children().isEmpty() ? current : new HelpItem(current.label(), current.text(),
          replace(item.children(), replacements), current.richText(), current.image());
    }).toList();
  }

  // Solo las guías que existen en el mismo manual: un enlace roto
  // es peor que no mostrarlo.
  private List<HelpFeatureDetail.Reference> references(
      HelpAudience audience, UUID organizationId, String own, List<HelpManualChunk> blocks) {
    List<String> wanted = HelpBlockItems.referencedNumbers(blocks.stream().map(HelpManualChunk::content).toList())
        .stream().filter(number -> !number.equals(own)).toList();
    if (wanted.isEmpty()) {
      return List.of();
    }
    Map<String, String> titles = new LinkedHashMap<>();
    chunks.listFeatures(audience, organizationId, null)
        .forEach(ref -> titles.put(ref.featureNumber(), ref.featureTitle()));
    wanted.stream().filter(number -> !titles.containsKey(number)).forEach(
        number -> LOG.debug("Referencia descartada: {} cita {}", own, number));
    return wanted.stream().filter(titles::containsKey)
        .map(number -> new HelpFeatureDetail.Reference(number, titles.get(number)))
        .toList();
  }

  private static String purposeOf(String logicContent) {
    return logicContent == null ? "" : HelpBlockItems.purpose(HelpBlockType.LOGICA, logicContent);
  }

  private static HelpManualInfo info(HelpManual manual) {
    return new HelpManualInfo(manual.audience(), manual.version(), manual.activatedAt());
  }
}

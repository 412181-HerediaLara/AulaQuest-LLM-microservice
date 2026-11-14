package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpFeatureRoutePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpStepImagePort;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudience;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpBlockType;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManualChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpStepDetail;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpTitleKey;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * Arma la estructura del carrusel que acompaña a la respuesta del chat cuando
 * trae el Paso a paso de una funcionalidad con imágenes.
 */
@Component
public class HelpChatGuideBuilder {

  /** Tipo de paso de ubicación. */
  static final String LOCATION = "LOCATION";

  /** Tipo de paso del procedimiento. */
  static final String STEP = "STEP";

  /** Primer punto seguido de espacio: separa la ruta de lo que sigue. */
  private static final Pattern SENTENCE_END = Pattern.compile("\\.\\s");

  /** Separador de migas. */
  private static final String CRUMB_SEPARATOR = "›";

  /** Ruta de navegación, normalizada. */
  private static final String ROUTE_LABEL = HelpText.normalize("Ruta de Navegación Exacta");

  /** Sugerencias por apartado, en orden. Cada mensaje se resuelve como repregunta. */
  private static final Map<HelpBlockType, HelpChatGuide.Suggestion> SUGGESTIONS = suggestions();

  /** Detalles de pasos (imágenes y negritas). */
  private final HelpStepImagePort stepImages;

  /** Rutas de pantalla de las guías. */
  private final HelpFeatureRoutePort routes;

  /**
   * @param stepImagesParam puerto de detalles de pasos
   * @param routesParam puerto de rutas de pantalla
   */
  public HelpChatGuideBuilder(HelpStepImagePort stepImagesParam, HelpFeatureRoutePort routesParam) {
    this.stepImages = stepImagesParam;
    this.routes = routesParam;
  }

  /**
   * @param audience audiencia del llamador
   * @param blocks apartados de una sola funcionalidad
   * @return la guía; vacío si ningún paso tiene imagen
   */
  public Optional<HelpChatGuide> build(HelpAudience audience, List<HelpManualChunk> blocks) {
    if (blocks.isEmpty()) {
      return Optional.empty();
    }
    HelpManualChunk first = blocks.get(0);
    String number = first.section().featureNumber();
    List<HelpStepDetail> details = stepImages.findByFeature(first.manualId(), number);
    if (details.stream().noneMatch(detail -> detail.image() != null)) {
      return Optional.empty();
    }
    Map<HelpBlockType, String> byType = new EnumMap<>(HelpBlockType.class);
    blocks.forEach(chunk -> byType.put(chunk.section().blockType(), chunk.content()));

    List<HelpItem> locationItems = HelpBlockItems.parse(HelpBlockType.UBICACION, byType.get(HelpBlockType.UBICACION));
    List<HelpItem> procedure = HelpBlockItems.parse(HelpBlockType.PROCEDIMIENTO,
        byType.get(HelpBlockType.PROCEDIMIENTO));
    List<HelpChatGuide.Step> steps = new ArrayList<>(steps(LOCATION, HelpBlockType.UBICACION, locationItems, details));
    List<HelpChatGuide.Step> procedureSteps = steps(STEP, HelpBlockType.PROCEDIMIENTO, procedure, details);
    steps.addAll(procedureSteps);

    String title = first.section().featureTitle();
    Route route = route(locationItems);
    return Optional.of(new HelpChatGuide(number, title, purpose(blocks), procedureSteps.size(), route.crumbs(),
        routes.findByTitleKey(audience, HelpTitleKey.of(title)).orElse(null), route.note(), List.copyOf(steps),
        suggestions(byType)));
  }

  private static List<HelpChatGuide.Step> steps(
      String kind, HelpBlockType type, List<HelpItem> items, List<HelpStepDetail> details) {
    List<HelpChatGuide.Step> out = new ArrayList<>();
    List<HelpItem> ordered = HelpStepOrder.steps(type, items);
    for (int index = 0; index < ordered.size(); index++) {
      HelpItem item = ordered.get(index);
      Optional<HelpStepDetail> detail = detailOf(details, type, index);
      String text = detail.map(HelpStepDetail::richText).filter(rich -> !rich.isBlank()).orElse(item.text());
      List<String> bullets = item.children().stream().map(HelpItem::text).filter(line -> !line.isBlank()).toList();
      out.add(new HelpChatGuide.Step(kind, index + 1, text, bullets.isEmpty() ? null : bullets,
          detail.map(HelpStepDetail::image).orElse(null)));
    }
    return out;
  }

  private static Optional<HelpStepDetail> detailOf(List<HelpStepDetail> details, HelpBlockType type, int index) {
    return details.stream().filter(detail -> detail.blockType() == type && detail.stepIndex() == index).findFirst();
  }

  private static String purpose(List<HelpManualChunk> blocks) {
    HelpManualChunk source = blocks.stream()
        .filter(chunk -> chunk.section().blockType() == HelpBlockType.LOGICA).findFirst().orElse(blocks.get(0));
    String purpose = HelpBlockItems.purpose(source.section().blockType(), source.content());
    return purpose.isBlank() ? null : purpose;
  }

  // La ruta se corta en el primer punto y seguido: lo que sigue es una nota.
  private static Route route(List<HelpItem> locationItems) {
    String text = locationItems.stream()
        .filter(item -> item.label() != null && ROUTE_LABEL.equals(HelpText.normalize(item.label())))
        .map(HelpItem::text).findFirst().orElse("").strip();
    Matcher end = SENTENCE_END.matcher(text);
    String path = text;
    String rest = "";
    if (end.find()) {
      path = text.substring(0, end.start());
      rest = text.substring(end.end()).strip();
    }
    String note = rest.isBlank() ? null : rest;
    String cleanPath = path.strip().replaceAll("[:.]$", "").strip();
    List<String> crumbs = cleanPath.isEmpty() ? List.of()
        : Arrays.stream(cleanPath.split(CRUMB_SEPARATOR)).map(String::strip)
            .filter(crumb -> !crumb.isEmpty()).toList();
    return new Route(crumbs, note);
  }

  private static List<HelpChatGuide.Suggestion> suggestions(Map<HelpBlockType, String> byType) {
    return SUGGESTIONS.entrySet().stream()
        .filter(entry -> !Objects.toString(byType.get(entry.getKey()), "").isBlank())
        .map(Map.Entry::getValue).toList();
  }

  private static Map<HelpBlockType, HelpChatGuide.Suggestion> suggestions() {
    Map<HelpBlockType, HelpChatGuide.Suggestion> map = new EnumMap<>(HelpBlockType.class);
    map.put(HelpBlockType.LOGICA, new HelpChatGuide.Suggestion("¿Qué es?", "¿Qué es?"));
    map.put(HelpBlockType.RESULTADO,
        new HelpChatGuide.Suggestion("¿Qué esperar al terminar?", "¿Qué pasa después?"));
    map.put(HelpBlockType.ERRORES, new HelpChatGuide.Suggestion("Errores comunes", "¿Qué errores hay?"));
    return map;
  }

  private record Route(List<String> crumbs, String note) { }
}

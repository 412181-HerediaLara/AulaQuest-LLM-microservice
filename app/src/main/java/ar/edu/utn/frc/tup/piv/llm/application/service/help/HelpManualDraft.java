package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpBlockType;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpPublishReport;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/** Funcionalidad en construcción mientras se recorren las líneas del manual. */
final class HelpManualDraft {

  /** Líneas de continuación admitidas en un título partido. */
  private static final int MAX_EXTRA_TITLE_LINES = 2;

  /** Largo máximo de un título (columnas de 300 caracteres). */
  private static final int MAX_TITLE_LENGTH = 300;

  /** Número del grupo. */
  private final int groupNumber;
  /** Título del grupo. */
  private final String groupTitle;
  /** Clave de la funcionalidad. */
  private final String featureNumber;
  /** Título de la funcionalidad (se completa si el encabezado se parte en líneas). */
  private String featureTitle;
  /** Líneas de continuación ya unidas al título. */
  private int extraTitleLines;
  /** Página donde empieza. */
  private final int page;
  /** Líneas por apartado. */
  private final Map<HelpBlockType, List<String>> lines = new EnumMap<>(HelpBlockType.class);
  /** Ruta de pantalla embebida (puede ser null). */
  private String route;
  /** Avisos de rutas inválidas; se informan solo si la funcionalidad se publica. */
  private final List<InvalidRoute> invalidRoutes = new ArrayList<>();

  HelpManualDraft(int groupNumberParam, String groupTitleParam, String numberParam, String titleParam,
      int pageParam) {
    this.groupNumber = groupNumberParam;
    this.groupTitle = groupTitleParam;
    this.featureNumber = numberParam;
    this.featureTitle = titleParam;
    this.page = pageParam;
  }

  String number() {
    return featureNumber;
  }

  // Un título partido sigue en la línea de abajo, antes del primer apartado.
  // Un título no termina en punto: un párrafo sí.
  boolean continuesTitle(String text) {
    return extraTitleLines < MAX_EXTRA_TITLE_LINES && !text.endsWith(".")
        && featureTitle.length() + 1 + text.length() <= MAX_TITLE_LENGTH;
  }

  void appendTitle(String continuation) {
    this.featureTitle = featureTitle + " " + continuation;
    this.extraTitleLines++;
  }

  void setRoute(String routeParam) {
    this.route = routeParam;
  }

  void warnInvalidRoute(String value, int routePage) {
    invalidRoutes.add(new InvalidRoute(value, routePage));
  }

  // Con el título ya completo: un título partido termina después de la ruta.
  List<HelpPublishReport.Entry> warnings() {
    return invalidRoutes.stream().map(invalid -> new HelpPublishReport.Entry(HelpManualRules.WARNING,
        HelpManualRules.ROUTE_INVALID, featureNumber, featureTitle, "La ruta de pantalla «" + invalid.value()
            + "» no es válida (página " + invalid.page() + "): la guía queda sin ruta", null)).toList();
  }

  void openBlock(HelpBlockType type) {
    lines.computeIfAbsent(type, key -> new ArrayList<>());
  }

  void addLine(HelpBlockType type, String text) {
    lines.get(type).add(text);
  }

  HelpParsedFeature toFeature() {
    Map<HelpBlockType, String> blocks = new EnumMap<>(HelpBlockType.class);
    lines.forEach((type, typeLines) -> {
      String text = HelpBlockRenderer.render(type, typeLines);
      if (!text.isBlank()) {
        blocks.put(type, text);
      }
    });
    return new HelpParsedFeature(groupNumber, groupTitle, featureNumber, featureTitle, page, blocks, route);
  }

  /**
   * Ruta inválida leída.
   *
   * @param value texto de la ruta
   * @param page página de la línea con la ruta
   */
  private record InvalidRoute(String value, int page) { }
}

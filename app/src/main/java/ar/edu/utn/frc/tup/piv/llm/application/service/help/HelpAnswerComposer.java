package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpBlockType;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpFeatureRef;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManualChunk;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Arma las respuestas del chat con plantillas fijas y el texto del manual, sin IA.
 */
final class HelpAnswerComposer {

  /** Capacidad inicial de los mensajes armados. */
  private static final int INITIAL_CAPACITY = 1024;

  /** Cantidad de grupos de un manual con un solo grupo. */
  private static final int SINGLE_GROUP = 1;

  /** Sangría de los ítems de una lista dentro de una respuesta. */
  private static final String CHILD_INDENT = "\n   - ";

  /** Máximo de líneas en un índice (las demás se buscan preguntando). */
  private static final int MAX_LIST_LINES = 10;

  private HelpAnswerComposer() {
    // Utilitaria sin estado.
  }

  /**
   * Respuesta sobre una funcionalidad.
   *
   * @param blocks apartados de la funcionalidad, en cualquier orden
   * @param requested apartado pedido, o null para la respuesta completa
   * @param seed pregunta, que decide la variante de las frases
   * @return texto listo para mostrar
   */
  public static String featureAnswer(List<HelpManualChunk> blocks, HelpBlockType requested, String seed) {
    Map<HelpBlockType, String> byType = new EnumMap<>(HelpBlockType.class);
    blocks.forEach(chunk -> byType.put(chunk.section().blockType(), chunk.content()));
    var ref = blocks.get(0).section();
    StringBuilder out = new StringBuilder(INITIAL_CAPACITY).append(opener(seed, ref.featureTitle()));

    Set<HelpBlockType> shown = new LinkedHashSet<>();
    // Sin palabra clave: la ruta en una línea y los pasos.
    // El propósito solo sale con «qué es».
    boolean steps = requested == null || requested == HelpBlockType.PROCEDIMIENTO;
    if (steps) {
      shown.add(HelpBlockType.UBICACION);
      shown.add(HelpBlockType.PROCEDIMIENTO);
    } else {
      shown.add(requested);
    }
    boolean any = false;
    for (HelpBlockType type : shown) {
      String text = steps && type == HelpBlockType.UBICACION
          ? routeLine(byType.get(type)) : readable(type, byType.get(type));
      if (text != null && !text.isBlank()) {
        out.append("\n\n").append(type.label()).append(":\n").append(text);
        any = true;
      }
    }
    if (!any) {
      out.append("\n\nEste apartado no está detallado en el manual para esta funcionalidad.");
    }
    return out.append("\n\n").append(closing(seed, requested == null || requested == HelpBlockType.PROCEDIMIENTO))
        .toString();
  }

  // La ruta de navegación en una sola línea: «Menú lateral › «Monitoreo» › …».
  private static String routeLine(String content) {
    if (content == null) {
      return null;
    }
    return String.join(" › ", HelpBlockItems.location(HelpBlockItems.parse(HelpBlockType.UBICACION, content)));
  }

  private static String opener(String seed, String title) {
    String name = "«" + title + "»";
    return HelpPhrases.pick(seed,
        "Claro, te cuento sobre " + name + ".",
        "Dale, mirá cómo funciona " + name + ".",
        "Con gusto, esto es lo que necesitás saber de " + name + ".");
  }

  private static String closing(String seed, boolean full) {
    return full
        ? HelpPhrases.pick(seed,
            "Si querés, preguntame qué es, los errores comunes, qué esperar al terminar o cómo deshacerlo.",
            "¿Te ayudo con algo más? Puedo contarte qué es, los errores comunes, el resultado esperado o cómo deshacerlo.")
        : HelpPhrases.pick(seed,
            "¿Querés ver otro apartado? Preguntame por los pasos, dónde se encuentra o los errores comunes.",
            "¿Seguimos? Puedo mostrarte los pasos, dónde está o los errores comunes.");
  }

  /**
   * Aviso cuando se pidió un número de funcionalidad que el manual no tiene.
   *
   * @param featureNumber número escrito por la persona
   * @return texto listo para mostrar
   */
  public static String unknownFeature(String featureNumber) {
    return "No encontré la funcionalidad " + featureNumber + " en el manual. Contame qué querés hacer o pedime "
        + "«qué puedo hacer» para ver las áreas disponibles.";
  }

  /**
   * Pregunta de aclaración cuando hay varias funcionalidades parecidas.
   *
   * @param options candidatas, de la más a la menos parecida
   * @return texto listo para mostrar
   */
  public static String disambiguation(List<HelpFeatureRef> options) {
    StringBuilder out = new StringBuilder(INITIAL_CAPACITY)
        .append("Encontré varias funcionalidades que podrían ser lo que buscás. ¿Cuál te interesa?");
    boolean severalAreas = options.stream().map(HelpFeatureRef::groupNumber).distinct().count() > 1;
    int position = 1;
    for (HelpFeatureRef option : options) {
      out.append('\n').append(position++).append(") ").append(option.featureTitle());
      if (severalAreas) {
        out.append(" (").append(option.groupTitle()).append(')');
      }
    }
    return out.append("\n\nRespondeme con el número de la lista (por ejemplo «1» o «la segunda»)"
        + " o contame con más detalle qué querés hacer.").toString();
  }

  /**
   * Índice de las funcionalidades de un grupo.
   *
   * @param features funcionalidades del grupo
   * @return texto listo para mostrar
   */
  public static String groupIndex(List<HelpFeatureRef> features) {
    HelpFeatureRef first = features.get(0);
    StringBuilder out = new StringBuilder(INITIAL_CAPACITY).append("En «").append(first.groupTitle())
        .append("» podés consultar:");
    features.stream().limit(MAX_LIST_LINES).forEach(f ->
        out.append("\n- ").append(f.featureTitle()));
    if (features.size() > MAX_LIST_LINES) {
      out.append("\n…y ").append(features.size() - MAX_LIST_LINES).append(" más.");
    }
    return out.append("\n\nContame qué querés hacer.").toString();
  }

  /**
   * Índice de los grupos disponibles.
   *
   * @param features todas las funcionalidades del manual
   * @return texto listo para mostrar
   */
  public static String groupsIndex(List<HelpFeatureRef> features) {
    Map<Integer, String> groups = new java.util.TreeMap<>();
    features.forEach(f -> groups.putIfAbsent(f.groupNumber(), f.groupTitle()));
    if (groups.size() == SINGLE_GROUP) {
      return groupIndex(features);
    }
    StringBuilder out = new StringBuilder(INITIAL_CAPACITY).append("Estas son las áreas con ayuda disponible:");
    groups.entrySet().stream().limit(MAX_LIST_LINES).forEach(e ->
        out.append("\n- ").append(e.getValue()));
    if (groups.size() > MAX_LIST_LINES) {
      out.append("\n…y ").append(groups.size() - MAX_LIST_LINES).append(" áreas más.");
    }
    return out.append("\n\nPreguntame por cualquier tema o decime el área para ver sus funcionalidades.")
        .toString();
  }

  // Texto del apartado sin etiquetas repetidas del manual: la lógica se
  // resume en su propósito y la ubicación en la ruta. El procedimiento ya
  // viene numerado.
  private static String readable(HelpBlockType type, String content) {
    if (content == null) {
      return null;
    }
    if (type == HelpBlockType.PROCEDIMIENTO) {
      return content;
    }
    if (type == HelpBlockType.LOGICA) {
      return HelpBlockItems.purpose(type, content);
    }
    return HelpBlockItems.parse(type, content).stream()
        .map(item -> itemText(type, item)).collect(Collectors.joining("\n"));
  }

  private static String itemText(HelpBlockType type, HelpItem item) {
    StringBuilder out = new StringBuilder(headline(type, item));
    item.children().forEach(child -> out.append(CHILD_INDENT).append(headline(type, child)));
    return out.toString();
  }

  // La ubicación muestra solo la ruta. Una etiqueta del manual se conserva
  // con su texto y un error se muestra como «mensaje»: explicación.
  private static String headline(HelpBlockType type, HelpItem item) {
    if (item.label() == null || type == HelpBlockType.UBICACION && !item.text().isBlank()) {
      return item.text();
    }
    String label = HelpBlockItems.isKnownLabel(item.label()) ? item.label() : "«" + item.label() + "»";
    return item.text().isBlank() ? label : label + ": " + item.text();
  }
}

package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpBlockType;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpFeatureRef;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManualChunk;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * Arma las respuestas del chat con plantillas fijas y el texto del manual, sin IA.
 */
@Component
public class HelpAnswerComposer {

  /** Capacidad inicial de los mensajes armados. */
  private static final int INITIAL_CAPACITY = 1024;

  /** Cantidad de grupos de un manual con un solo grupo. */
  private static final int SINGLE_GROUP = 1;

  /** Máximo de líneas en un índice (las demás se buscan preguntando). */
  private static final int MAX_LIST_LINES = 10;

  /** Constructor. */
  public HelpAnswerComposer() {
    init();
  }

  private void init() {
    // No-op constructor for PMD compliance
  }

  /**
   * Respuesta sobre una funcionalidad.
   *
   * @param blocks apartados de la funcionalidad, en cualquier orden
   * @param requested apartado pedido, o null para la respuesta completa
   * @param seed pregunta, que decide la variante de las frases
   * @return texto listo para mostrar
   */
  public String featureAnswer(List<HelpManualChunk> blocks, HelpBlockType requested, String seed) {
    Map<HelpBlockType, String> byType = new EnumMap<>(HelpBlockType.class);
    blocks.forEach(chunk -> byType.put(chunk.section().blockType(), chunk.content()));
    var ref = blocks.get(0).section();
    StringBuilder out = new StringBuilder(INITIAL_CAPACITY).append(opener(seed, ref.featureTitle(), ref.featureNumber()));

    Set<HelpBlockType> shown = new LinkedHashSet<>();
    if (requested == null || requested == HelpBlockType.PROCEDIMIENTO) {
      if (requested == null) {
        shown.add(HelpBlockType.LOGICA);
      }
      shown.add(HelpBlockType.UBICACION);
      shown.add(HelpBlockType.PROCEDIMIENTO);
    } else {
      shown.add(requested);
    }
    boolean any = false;
    for (HelpBlockType type : shown) {
      String text = type == HelpBlockType.LOGICA ? purpose(byType.get(type)) : byType.get(type);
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

  private String opener(String seed, String title, String number) {
    String name = "«" + title + "» (" + number + ")";
    return HelpPhrases.pick(seed,
        "Claro, te cuento sobre " + name + ".",
        "Dale, mirá cómo funciona " + name + ".",
        "Con gusto, esto es lo que necesitás saber de " + name + ".");
  }

  private String closing(String seed, boolean full) {
    return full
        ? HelpPhrases.pick(seed,
            "Si querés, preguntame por los errores comunes, qué esperar al terminar o cómo deshacerlo.",
            "¿Te ayudo con algo más? Puedo contarte los errores comunes, el resultado esperado o cómo deshacerlo.")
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
  public String unknownFeature(String featureNumber) {
    return "No encontré la funcionalidad " + featureNumber + " en el manual. Contame qué querés hacer o pedime "
        + "«qué puedo hacer» para ver las áreas disponibles.";
  }

  /**
   * Pregunta de aclaración cuando hay varias funcionalidades parecidas.
   *
   * @param options candidatas, de la más a la menos parecida
   * @return texto listo para mostrar
   */
  public String disambiguation(List<HelpFeatureRef> options) {
    StringBuilder out = new StringBuilder(INITIAL_CAPACITY)
        .append("Encontré varias funcionalidades que podrían ser lo que buscás. ¿Cuál te interesa?");
    int position = 1;
    for (HelpFeatureRef option : options) {
      out.append('\n').append(position++).append(") ").append(option.featureTitle())
          .append(" (").append(option.featureNumber()).append(", ").append(option.groupTitle()).append(')');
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
  public String groupIndex(List<HelpFeatureRef> features) {
    HelpFeatureRef first = features.get(0);
    StringBuilder out = new StringBuilder(INITIAL_CAPACITY).append("En «").append(first.groupTitle()).append("» (")
        .append(first.groupNumber()).append(") podés consultar:");
    features.stream().limit(MAX_LIST_LINES).forEach(f ->
        out.append("\n- ").append(f.featureNumber()).append(' ').append(f.featureTitle()));
    if (features.size() > MAX_LIST_LINES) {
      out.append("\n…y ").append(features.size() - MAX_LIST_LINES).append(" más.");
    }
    return out.append("\n\nContame qué querés hacer o decime el número de la funcionalidad.").toString();
  }

  /**
   * Índice de los grupos disponibles.
   *
   * @param features todas las funcionalidades del manual
   * @return texto listo para mostrar
   */
  public String groupsIndex(List<HelpFeatureRef> features) {
    Map<Integer, String> groups = new java.util.TreeMap<>();
    features.forEach(f -> groups.putIfAbsent(f.groupNumber(), f.groupTitle()));
    if (groups.size() == SINGLE_GROUP) {
      return groupIndex(features);
    }
    StringBuilder out = new StringBuilder(INITIAL_CAPACITY).append("Estas son las áreas con ayuda disponible:");
    groups.entrySet().stream().limit(MAX_LIST_LINES).forEach(e ->
        out.append("\n- ").append(e.getKey()).append(". ").append(e.getValue()));
    if (groups.size() > MAX_LIST_LINES) {
      out.append("\n…y ").append(groups.size() - MAX_LIST_LINES).append(" áreas más.");
    }
    return out.append("\n\nPreguntame por cualquier tema o decime el área para ver sus funcionalidades.")
        .toString();
  }

  private String purpose(String logic) {
    if (logic == null) {
      return null;
    }
    return logic.lines().filter(l -> l.startsWith("Propósito")).findFirst().orElse(null);
  }
}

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

  /** Máximo de líneas en un índice. */
  private static final int MAX_LIST_LINES = 40;

  /** Invitación al terminar una respuesta completa. */
  private static final String FOOTER_FULL =
      "Si querés, preguntame por los errores comunes, qué esperar al terminar o cómo deshacerlo.";

  /** Invitación al terminar una respuesta de un solo apartado. */
  private static final String FOOTER_BLOCK =
      "¿Querés ver otro apartado? Preguntame por los pasos, dónde se encuentra o los errores comunes.";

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
   * @return texto listo para mostrar
   */
  public String featureAnswer(List<HelpManualChunk> blocks, HelpBlockType requested) {
    Map<HelpBlockType, String> byType = new EnumMap<>(HelpBlockType.class);
    blocks.forEach(chunk -> byType.put(chunk.section().blockType(), chunk.content()));
    var ref = blocks.get(0).section();
    StringBuilder out = new StringBuilder(INITIAL_CAPACITY).append(ref.featureTitle()).append(" (").append(ref.featureNumber()).append(')');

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
    return out.append("\n\n").append(requested == null || requested == HelpBlockType.PROCEDIMIENTO
        ? FOOTER_FULL : FOOTER_BLOCK).toString();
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
    for (HelpFeatureRef option : options) {
      out.append("\n- ").append(option.featureNumber()).append(' ').append(option.featureTitle())
          .append(" (").append(option.groupTitle()).append(')');
    }
    return out.append("\n\nEscribime el número (por ejemplo ").append(options.get(0).featureNumber())
        .append(") o contame con más detalle qué querés hacer.").toString();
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
    return out.append("\n\nDecime el número o preguntame cómo hacer algo.").toString();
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

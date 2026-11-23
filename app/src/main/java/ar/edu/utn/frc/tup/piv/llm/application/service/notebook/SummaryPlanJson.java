package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import ar.edu.utn.frc.tup.piv.llm.domain.notebook.SummaryPlan;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** El plan de un resumen en JSON (SDD 22): el mismo formato que devuelve el
 * modelo, que se guarda en la base y que viaja en el contrato, con claves en
 * snake_case. La lectura es tolerante: una opción fuera del catálogo toma la de
 * por defecto y un plan inválido no se acepta. */
public final class SummaryPlanJson {
  /** Campo del título, del plan y de cada sección. */
  private static final String TITLE = "title";
  /** Lector y escritor compartido; es seguro entre hilos una vez configurado. */
  private static final ObjectMapper MAPPER = new ObjectMapper();

  private SummaryPlanJson() { }

  /** @param plan plan a escribir
   * @return el plan en JSON */
  public static String write(SummaryPlan plan) {
    try {
      return MAPPER.writeValueAsString(node(plan));
    } catch (JsonProcessingException impossible) {
      throw new IllegalStateException("No se pudo escribir el plan", impossible);
    }
  }

  /** @param plan plan a escribir
   * @return el plan como árbol JSON */
  public static ObjectNode node(SummaryPlan plan) {
    ObjectNode root = MAPPER.createObjectNode();
    root.put(TITLE, plan.title());
    root.put("goal", plan.goal());
    root.put("level", plan.level().wire());
    ArrayNode sections = root.putArray("sections");
    for (SummaryPlan.Section section : plan.sections()) {
      ObjectNode item = sections.addObject();
      item.put("id", section.id());
      item.put(TITLE, section.title());
      item.put("focus", section.focus());
      item.put("depth", section.depth().wire());
      item.put("examples", section.examples());
      item.put("uncovered", section.uncovered());
    }
    plan.emphasis().forEach(root.putArray("emphasis")::add);
    plan.exclude().forEach(root.putArray("exclude")::add);
    return root;
  }

  /** @param json texto JSON, puede ser {@code null}
   * @return el plan, o vacío si no es un plan válido */
  public static Optional<SummaryPlan> read(String json) {
    if (json == null || json.isBlank()) {
      return Optional.empty();
    }
    try {
      return read(MAPPER.readTree(json));
    } catch (JsonProcessingException invalid) {
      return Optional.empty();
    }
  }

  /** @param root árbol JSON, puede ser {@code null}
   * @return el plan, o vacío si no es un plan válido */
  public static Optional<SummaryPlan> read(JsonNode root) {
    if (root == null || !root.isObject()) {
      return Optional.empty();
    }
    List<SummaryPlan.Section> sections = new ArrayList<>();
    for (JsonNode item : iterable(root.path("sections"))) {
      if (item.isObject() && sections.size() < SummaryPlan.MAX_SECTIONS) {
        section(item).ifPresent(sections::add);
      }
    }
    try {
      return Optional.of(new SummaryPlan(text(root, TITLE), text(root, "goal"),
          SummaryPlan.Level.of(text(root, "level")).orElse(SummaryPlan.Level.INTERMEDIATE), sections,
          strings(root.path("emphasis")), strings(root.path("exclude"))));
    } catch (IllegalArgumentException invalid) {
      return Optional.empty();
    }
  }

  private static Optional<SummaryPlan.Section> section(JsonNode item) {
    try {
      return Optional.of(new SummaryPlan.Section(text(item, "id"), text(item, TITLE), text(item, "focus"),
          SummaryPlan.Depth.of(text(item, "depth")).orElse(SummaryPlan.Depth.NORMAL),
          item.path("examples").asBoolean(false), item.path("uncovered").asBoolean(false)));
    } catch (IllegalArgumentException invalid) {
      return Optional.empty();
    }
  }

  private static String text(JsonNode node, String field) {
    JsonNode value = node.get(field);
    return value == null || !value.isValueNode() || value.isNull() ? null : value.asText();
  }

  private static List<String> strings(JsonNode array) {
    List<String> values = new ArrayList<>();
    for (JsonNode item : iterable(array)) {
      if (item.isValueNode() && !item.isNull()) {
        values.add(item.asText());
      }
    }
    return values;
  }

  private static Iterable<JsonNode> iterable(JsonNode node) {
    return node != null && node.isArray() ? node : List.of();
  }
}

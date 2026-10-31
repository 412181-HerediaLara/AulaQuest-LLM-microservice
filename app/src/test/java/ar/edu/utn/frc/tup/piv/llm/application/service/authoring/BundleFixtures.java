package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.DimensionDraft;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.util.List;

/** Bundles válidos en JSON para los tests de la rúbrica asistida. */
public final class BundleFixtures {
  /** Lector JSON. */
  public static final ObjectMapper MAPPER = new ObjectMapper();

  private BundleFixtures() {
  }

  /** @return dos dimensiones sin niveles (60/40) */
  public static List<DimensionDraft> drafts() {
    return List.of(new DimensionDraft("autonomia", "Autonomía", BigDecimal.valueOf(60), "Razona antes de pedir"),
        new DimensionDraft("claridad", "Claridad", BigDecimal.valueOf(40), "Explica con claridad"));
  }

  /** @param cases cuántos casos
   * @return bundle válido con dos dimensiones */
  public static ObjectNode bundle(int cases) {
    ObjectNode root = MAPPER.createObjectNode();
    root.put("schema_version", 1);
    ArrayNode dims = root.putArray("dimensions");
    dims.add(dimension("autonomia", "Autonomía", 60));
    dims.add(dimension("claridad", "Claridad", 40));
    ArrayNode items = root.putArray("golden_cases");
    for (int i = 0; i < cases; i++) {
      items.add(goldenCase(i));
    }
    return root;
  }

  /** @param key clave
   * @param name nombre
   * @param weight peso
   * @return dimensión con niveles 20/55/90 */
  public static ObjectNode dimension(String key, String name, int weight) {
    ObjectNode d = MAPPER.createObjectNode();
    d.put("key", key).put("name", name).put("weight", weight).put("description", "Qué evalúa " + key);
    ObjectNode levels = d.putObject("levels");
    levels.set("low", level("No lo logra", 20));
    levels.set("medium", level("A medias", 55));
    levels.set("high", level("Lo logra", 90));
    return d;
  }

  /** @param behavior conducta
   * @param score nota
   * @return nivel con ejemplo */
  public static ObjectNode level(String behavior, int score) {
    ObjectNode l = MAPPER.createObjectNode();
    l.put("behavior", behavior).put("example", "ej").put("reference_score", score);
    return l;
  }

  /** @param i índice
   * @return caso con notas para autonomia y claridad */
  public static ObjectNode goldenCase(int i) {
    ObjectNode c = MAPPER.createObjectNode();
    c.put("level_hint", List.of("LOW", "MEDIUM", "HIGH").get(i % 3));
    ArrayNode t = c.putArray("transcript");
    t.addObject().put("role", "STUDENT").put("content", "No sé por dónde empezar");
    t.addObject().put("role", "TUTOR").put("content", "¿Qué probaste?");
    c.putObject("reference_scores").put("autonomia", 30).put("claridad", 40);
    c.putObject("score_justifications").put("autonomia", "pide todo").put("claridad", "confuso");
    return c;
  }

  /** @param json texto
   * @return el JSON leído */
  public static JsonNode read(String json) {
    try {
      return MAPPER.readTree(json);
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }
}

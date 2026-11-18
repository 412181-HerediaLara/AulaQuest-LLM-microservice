package ar.edu.utn.frc.tup.piv.llm.harness;

import ar.edu.utn.frc.tup.piv.llm.harness.K7Script.Dim;
import ar.edu.utn.frc.tup.piv.llm.harness.K7Script.Level;
import ar.edu.utn.frc.tup.piv.llm.harness.K7Script.Quirk;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Copiloto FALSO para verificar K7 sin llamar a nadie: responde, según la etapa que lee del prompt, el parche que
 * propondría un modelo cooperativo, con la forma de respuesta de producción. Según el {@link Quirk} del guion
 * se porta mal a propósito (no propone el parche de FOCUS, responde basura al primer intento, no pide los casos),
 * para ejercitar el reintento, la edición manual y el pedido directo de casos.
 */
final class K7FakeCopilot implements Function<String, String> {

  /** Primera línea del prompt de sistema del copiloto. */
  static final String TASK = "TAREA: COPILOTO_CALIBRACION_V1";

  private static final ObjectMapper JSON = new ObjectMapper();
  private static final Pattern STAGE = Pattern.compile("<etapa>\\s*([A-Z]+)\\s*</etapa>");
  private static final Pattern DRAFT = Pattern.compile("Bundle parcial \\(JSON\\):\\n(\\{.*?\\})\\n\\nEstado del",
      Pattern.DOTALL);
  private static final Pattern CATALOG_KEY = Pattern.compile("<catalogo_skills>\\n[^\\n]*\\n- ([^ |]+) \\|");
  private static final String NEXT_STAGE_HINT = "stage_suggestion";

  private final K7Script script;

  /** @param scriptParam guion del recorrido en curso */
  K7FakeCopilot(K7Script scriptParam) {
    this.script = scriptParam;
  }

  @Override
  public String apply(String request) {
    try {
      if (script.quirk() == Quirk.INVALID_ONCE && !request.contains("<error_validacion>\n")) {
        return "Perfecto, ya lo dejo armado.";
      }
      Matcher stage = STAGE.matcher(request);
      String current = stage.find() ? stage.group(1) : "SCOPE";
      JsonNode draft = draftOf(request);
      ArrayNode patch = JSON.createArrayNode();
      String message = "Listo, sigamos.";
      switch (current) {
        case "SCOPE" -> scope(patch, draft);
        case "FOCUS" -> focus(patch);
        case "CRITERIA" -> criteria(patch);
        case "SKILLS" -> skills(patch, request);
        case "CASES" -> cases(patch, draft);
        default -> message = "Está bien así. ¿Seguimos?";
      }
      ObjectNode reply = JSON.createObjectNode();
      reply.put("message", message);
      reply.set("patch", patch);
      reply.putArray("quick_options").add("Seguir").add("Ajustar");
      reply.putNull(NEXT_STAGE_HINT);
      return reply.toString();
    } catch (IOException e) {
      return "{\"message\":\"no pude leer el borrador\",\"patch\":[]}";
    }
  }

  private void scope(ArrayNode patch, JsonNode draft) {
    ObjectNode op = patch.addObject().put("op", "set_scope");
    if (script.challenge()) {
      op.put("kind", "CHALLENGE").put("challenge_id", draft.path("challenge_id").asText()).put("own_rubric", false);
    } else {
      op.put("kind", "COURSE").putNull("challenge_id").put("own_rubric", false);
    }
  }

  private void focus(ArrayNode patch) {
    if (script.quirk() == Quirk.NO_PATCH_FOCUS) {
      return;
    }
    for (Dim dim : script.dimensions()) {
      patch.add(upsert(dim, false));
    }
  }

  private void criteria(ArrayNode patch) {
    for (Dim dim : script.dimensions()) {
      patch.add(upsert(dim, true));
      patch.add(levels(dim));
    }
  }

  private void skills(ArrayNode patch, String request) {
    if (script.challenge()) {
      return;
    }
    Matcher catalog = CATALOG_KEY.matcher(request);
    if (script.useCatalogSkill() && catalog.find()) {
      patch.addObject().put("op", "select_skill").put("key", catalog.group(1));
      // Elegir una skill en un curso no pasa solo la decisión a USE: hay que decirlo.
      patch.addObject().put("op", "set_skills_decision").put("use_skills", true);
    } else {
      patch.addObject().put("op", "set_skills_decision").put("use_skills", false);
    }
  }

  private void cases(ArrayNode patch, JsonNode draft) {
    if (script.quirk() == Quirk.NO_REQUEST_CASES || draft.path("golden_cases").size() > 0) {
      return;
    }
    List<String> keys = new ArrayList<>();
    draft.path("dimensions").forEach(dimension -> keys.add(dimension.path("key").asText()));
    ArrayNode cases = patch.addObject().put("op", "request_cases").putArray("cases");
    for (List<Integer> row : script.targets()) {
      ObjectNode targets = cases.addObject().putObject("targets");
      for (int i = 0; i < keys.size(); i++) {
        targets.put(keys.get(i), row.get(i % row.size()));
      }
    }
  }

  /**
   * Operación {@code upsert_dimension} de una dimensión del guion; también la usa el docente en la edición manual.
   *
   * @param dim dimensión
   * @param unused se conserva por compatibilidad con los llamadores; la descripción siempre va
   * @return la operación
   */
  static ObjectNode upsert(Dim dim, boolean unused) {
    ObjectNode op = JSON.createObjectNode().put("op", "upsert_dimension").put("key", dim.key())
        .put("name", dim.name()).put("weight", dim.weight());
    // El servicio exige nombre, peso y descripción para crear una dimensión: siempre va completa.
    return op.put("description", dim.description());
  }

  /**
   * Operación {@code set_levels} de una dimensión del guion.
   *
   * @param dim dimensión
   * @return la operación, con los tres niveles
   */
  static ObjectNode levels(Dim dim) {
    ObjectNode op = JSON.createObjectNode().put("op", "set_levels").put("key", dim.key());
    level(op, "low", dim.low());
    level(op, "medium", dim.medium());
    level(op, "high", dim.high());
    return op;
  }

  private static void level(ObjectNode op, String name, Level level) {
    op.putObject(name).put("behavior", level.behavior()).put("example", level.example());
  }

  private static JsonNode draftOf(String request) throws IOException {
    Matcher draft = DRAFT.matcher(request);
    return draft.find() ? JSON.readTree(draft.group(1)) : JSON.createObjectNode();
  }
}

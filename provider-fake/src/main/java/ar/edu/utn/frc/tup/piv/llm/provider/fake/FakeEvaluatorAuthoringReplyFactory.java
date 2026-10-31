package ar.edu.utn.frc.tup.piv.llm.provider.fake;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Respuestas fake del asistente del evaluador del tutor: un prompt detallado
 * de plantilla o un caso de golden set con notas fijas por nivel. Sirven para
 * probar la forma del contrato, nunca la calidad. */
final class FakeEvaluatorAuthoringReplyFactory {
  /** Marca de la plantilla del prompt detallado, sin el sufijo de versión:
   * una plantilla nueva no obliga a tocar el fake. */
  static final String PROMPT_DRAFT_TASK = "TAREA: PROMPT_DETALLADO_EVALUADOR_V";
  /** Marca de la plantilla de un caso de golden set, sin el sufijo de versión. */
  static final String GOLDEN_CASE_TASK = "TAREA: CASO_GOLDEN_SET_V";
  /** Marca de la validación previa de la rúbrica asistida. */
  static final String RUBRIC_PREFLIGHT_TASK = "TAREA: VALIDACION_PREVIA_RUBRICA_V";
  /** Marca de los niveles de la rúbrica asistida. */
  static final String RUBRIC_LEVELS_TASK = "TAREA: NIVELES_RUBRICA_V";
  /** Marca de un caso de la rúbrica asistida. */
  static final String RUBRIC_CASE_TASK = "TAREA: CASO_RUBRICA_V";
  /** Si el pedido del docente la trae, la validación previa dice que no alcanza. */
  static final String INSUFFICIENT_MARKER = "FAKE_INSUFICIENTE";
  /** Línea con las claves de las dimensiones del caso. */
  private static final Pattern KEYS = Pattern.compile("(?m)^CLAVES:\\s*([\\p{Ll}\\p{Nd}_,]+)\\s*$");
  /** Línea con el nivel buscado del caso. */
  private static final Pattern LEVEL = Pattern.compile("(?m)^NIVEL:\\s*(LOW|MEDIUM|HIGH)\\s*$");
  /** Nota fija por nivel. */
  private static final Map<String, Integer> SCORES = Map.of("LOW", 20, "MEDIUM", 55, "HIGH", 90);

  /** Serializador de las respuestas. */
  private final ObjectMapper json;

  /** @param jsonParam serializador de las respuestas */
  FakeEvaluatorAuthoringReplyFactory(ObjectMapper jsonParam) {
    this.json = jsonParam;
  }

  /** @param prompt prompt de sistema y de usuario ya concatenados
   * @return la respuesta fake en JSON */
  String create(String prompt) {
    if (prompt.contains(PROMPT_DRAFT_TASK)) {
      return promptDraft();
    }
    if (prompt.contains(GOLDEN_CASE_TASK) || prompt.contains(RUBRIC_CASE_TASK)) {
      return goldenCase(prompt);
    }
    if (prompt.contains(RUBRIC_PREFLIGHT_TASK)) {
      return preflight(prompt);
    }
    if (prompt.contains(RUBRIC_LEVELS_TASK)) {
      return levels(prompt);
    }
    throw new ProviderException("UNKNOWN_FAKE_TASK", "El asistente fake no reconoce la tarea");
  }

  private String promptDraft() {
    ObjectNode reply = json.createObjectNode();
    reply.put("detailed_prompt", "Evaluá la conversación entre el alumno y el tutor con cada dimensión"
        + " de la rúbrica, usando sus anclas bajo, medio y alto. (Prompt de plantilla del proveedor fake.)");
    reply.putArray("warnings").addObject()
        .put("type", "ASSUMPTION").put("message", "Respuesta de plantilla: el proveedor fake no analiza el pedido.");
    return write(reply);
  }

  private String goldenCase(String prompt) {
    String level = group(LEVEL, prompt, "MEDIUM");
    List<String> keys = requestedKeys(prompt);
    ObjectNode reply = json.createObjectNode();
    var transcript = reply.putArray("transcript");
    transcript.addObject().put("role", "STUDENT").put("content", "No sé por dónde empezar el ejercicio.");
    transcript.addObject().put("role", "TUTOR").put("content", "¿Qué datos de entrada tenés y qué tiene que devolver?");
    ObjectNode scores = reply.putObject("reference_scores");
    ObjectNode reasons = reply.putObject("score_justifications");
    for (String key : keys) {
      scores.put(key, SCORES.get(level));
      reasons.put(key, "Nivel " + level + " de plantilla del proveedor fake.");
    }
    return write(reply);
  }

  private String preflight(String prompt) {
    ObjectNode reply = json.createObjectNode();
    boolean sufficient = !prompt.contains(INSUFFICIENT_MARKER);
    reply.put("sufficient", sufficient);
    var missing = reply.putArray("missing");
    if (!sufficient) {
      missing.addObject().put("dimension_key", requestedKeys(prompt).getFirst())
          .put("reason", "Falta decir qué conducta se observa (proveedor fake).");
    }
    return write(reply);
  }

  private String levels(String prompt) {
    ObjectNode reply = json.createObjectNode();
    var dimensions = reply.putArray("dimensions");
    for (String key : requestedKeys(prompt)) {
      ObjectNode levels = dimensions.addObject().put("key", key).putObject("levels");
      SCORES.forEach((level, score) -> levels.putObject(level.toLowerCase(Locale.ROOT))
          .put("behavior", "Conducta " + level + " de plantilla del proveedor fake.")
          .put("example", "Ejemplo " + level + " del proveedor fake.").put("reference_score", score));
    }
    return write(reply);
  }

  private static List<String> requestedKeys(String prompt) {
    return Arrays.stream(group(KEYS, prompt, "").split(",")).filter(k -> !k.isBlank()).toList();
  }

  private static String group(Pattern pattern, String text, String fallback) {
    Matcher matcher = pattern.matcher(text);
    return matcher.find() ? matcher.group(1) : fallback;
  }

  private String write(ObjectNode node) {
    try {
      return json.writeValueAsString(node);
    } catch (JsonProcessingException e) {
      throw new ProviderException("FAKE_SERIALIZATION", "No se pudo armar la respuesta fake", e);
    }
  }
}

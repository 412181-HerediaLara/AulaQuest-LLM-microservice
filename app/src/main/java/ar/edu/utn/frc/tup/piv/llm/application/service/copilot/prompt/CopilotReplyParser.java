package ar.edu.utn.frc.tup.piv.llm.application.service.copilot.prompt;

import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotStage;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotPatchOp;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotPatchParser;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotPatchViolation;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Convierte la respuesta del modelo en un CopilotReply, o en violaciones que no
 * dejan aplicar nada. JSON obligatorio (se tolera un solo envoltorio de código
 * json); mensaje, opciones y parche tienen topes que se rechazan, no se recortan.
 * El texto sale sin HTML, sin enlaces y sin control. Una etapa sugerida inválida
 * se descarta con aviso y no invalida el turno.
 */
public final class CopilotReplyParser {

  /** Largo máximo del mensaje para el docente, después de sanear. */
  public static final int MAX_MESSAGE = 1200;
  /** Cantidad máxima de opciones rápidas. */
  public static final int MAX_QUICK_OPTIONS = 4;
  /** Largo máximo de cada opción rápida, después de sanear. */
  public static final int MAX_QUICK_OPTION = 80;

  /** La respuesta no es JSON válido, o trae texto fuera del JSON. */
  public static final String NOT_JSON = "NOT_JSON";
  /** El JSON no es un objeto. */
  public static final String NOT_OBJECT = "NOT_OBJECT";

  /** Lector JSON estricto: rechaza texto después del JSON. */
  private static final ObjectMapper MAPPER = new ObjectMapper()
      .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
  /** Ruta del mensaje del docente en los errores. */
  private static final String MESSAGE_PATH = "/message";
  /** Envoltorio de código json que se tolera. */
  private static final Pattern JSON_FENCE = Pattern.compile("\\A\\s*```json\\s*(.*?)\\s*```\\s*\\z",
      Pattern.DOTALL);
  /** Caracteres de control, salvo el salto de línea que sí puede ir en el mensaje. */
  private static final Pattern CONTROL = Pattern.compile("[\\p{Cc}&&[^\\n]]");
  /** Un salto de línea en una opción rápida, que es de una sola línea. */
  private static final Pattern LINE_BREAK = Pattern.compile("\\R");
  /** Enlace en Markdown: se deja el texto del enlace y se quita la URL. */
  private static final Pattern MARKDOWN_LINK = Pattern.compile(
      "\\[([^\\]\\n]*)\\]\\((?:https?://|www\\.)[^)\\s]*\\)", Pattern.CASE_INSENSITIVE);
  /** Etiquetas HTML y comentarios. */
  private static final Pattern HTML = Pattern.compile("<!--.*?-->|</?[A-Za-z][^>]*>", Pattern.DOTALL);
  /** URL suelta, con http, https o www. */
  private static final Pattern URL = Pattern.compile("(?i)(?:https?://|www\\.)\\S+");
  /** Espacios y tabulaciones repetidos. */
  private static final Pattern SPACES = Pattern.compile("[ \\t]{2,}");
  /**
   * Prefijo de numeración de una opción rápida («1) », «a. », «2 - »). Las
   * opciones son respuestas completas: si el modelo las numera igual, se quita.
   */
  private static final Pattern NUMBERING = Pattern.compile("^\\s*(\\d+|[a-zA-Z])[).:-]\\s+");

  private CopilotReplyParser() {
  }

  /**
   * Resultado del parseo. Si hay violaciones, {@code reply} es null y no se
   * aplica nada.
   * @param reply respuesta validada, o null
   * @param violations motivos de rechazo, con su ruta
   * @param warnings avisos que no invalidan el turno (por ejemplo, una etapa
   * sugerida descartada)
   */
  public record Parsed(CopilotReply reply, List<CopilotPatchViolation> violations, List<String> warnings) {

    /** Copias defensivas de las listas. */
    public Parsed {
      violations = List.copyOf(violations);
      warnings = List.copyOf(warnings);
    }

    /** @return si la respuesta es válida y se puede usar */
    public boolean valid() {
      return reply != null && violations.isEmpty();
    }
  }

  /**
   * Parsea la respuesta del modelo.
   * @param raw texto tal como lo devolvió el modelo; puede ser null
   * @param dimensionKeys claves de las dimensiones del borrador, para validar
   * el parche
   * @return la respuesta validada, o las violaciones
   */
  public static Parsed parse(String raw, Set<String> dimensionKeys) {
    return parse(raw, dimensionKeys, Map.of());
  }

  /**
   * Parsea la respuesta del modelo con las anclas del borrador.
   * @param raw texto tal como lo devolvió el modelo; puede ser null
   * @param dimensionKeys claves de las dimensiones del borrador
   * @param anchors notas de las anclas por clave, para los objetivos de los
   * casos que el parche pide sin objetivos
   * @return la respuesta validada, o las violaciones
   */
  public static Parsed parse(String raw, Set<String> dimensionKeys, Map<String, List<Integer>> anchors) {
    var violations = new ArrayList<CopilotPatchViolation>();
    var warnings = new ArrayList<String>();
    JsonNode root = root(raw, violations);
    if (root == null) {
      return new Parsed(null, violations, warnings);
    }
    if (!root.isObject()) {
      violations.add(new CopilotPatchViolation("/", NOT_OBJECT, "La respuesta tiene que ser un objeto JSON"));
      return new Parsed(null, violations, warnings);
    }
    String message = message(root, violations);
    List<String> quickOptions = quickOptions(root, violations);
    CopilotStage stage = stage(root, warnings);
    List<CopilotPatchOp> ops = List.of();
    JsonNode patch = root.get("patch");
    if (patch != null && !patch.isNull()) {
      CopilotPatchParser.Parsed parsed = CopilotPatchParser.parse(patch, dimensionKeys, anchors);
      violations.addAll(parsed.violations());
      ops = withoutGuideMode(parsed.ops(), warnings);
    }
    if (!violations.isEmpty()) {
      return new Parsed(null, violations, warnings);
    }
    return new Parsed(new CopilotReply(message, ops, quickOptions, stage), violations, warnings);
  }

  // El modo de acompañamiento lo elige el docente en la tarjeta: si el modelo
  // manda set_guide_mode, se descarta con aviso (no es un error del turno).
  private static List<CopilotPatchOp> withoutGuideMode(List<CopilotPatchOp> ops, List<String> warnings) {
    List<CopilotPatchOp> kept = new ArrayList<>();
    for (CopilotPatchOp op : ops) {
      if (op instanceof CopilotPatchOp.SetGuideMode) {
        warnings.add("set_guide_mode descartada: el modo lo elige el docente en su tarjeta");
      } else {
        kept.add(op);
      }
    }
    return List.copyOf(kept);
  }

  private static JsonNode root(String raw, List<CopilotPatchViolation> violations) {
    if (raw == null || raw.isBlank()) {
      violations.add(new CopilotPatchViolation("/", NOT_JSON, "La respuesta está vacía"));
      return null;
    }
    var fence = JSON_FENCE.matcher(raw);
    String body = fence.matches() ? fence.group(1) : raw.strip();
    try {
      JsonNode node = MAPPER.readTree(body);
      if (node == null || node.isMissingNode()) {
        violations.add(new CopilotPatchViolation("/", NOT_JSON, "La respuesta no es JSON"));
        return null;
      }
      return node;
    } catch (JsonProcessingException e) {
      violations.add(new CopilotPatchViolation("/", NOT_JSON, "La respuesta no es JSON válido"));
      return null;
    }
  }

  private static String message(JsonNode root, List<CopilotPatchViolation> violations) {
    JsonNode node = root.get("message");
    if (node == null || node.isNull()) {
      violations.add(new CopilotPatchViolation(MESSAGE_PATH, CopilotPatchViolation.REQUIRED, "Falta el mensaje"));
      return null;
    }
    if (!node.isTextual()) {
      violations.add(new CopilotPatchViolation(MESSAGE_PATH, CopilotPatchViolation.INVALID_TYPE,
          "El mensaje tiene que ser texto"));
      return null;
    }
    String clean = sanitize(node.asText(), true);
    if (clean.isEmpty()) {
      violations.add(new CopilotPatchViolation(MESSAGE_PATH, CopilotPatchViolation.REQUIRED,
          "El mensaje está vacío"));
      return null;
    }
    if (clean.length() > MAX_MESSAGE) {
      violations.add(new CopilotPatchViolation(MESSAGE_PATH, CopilotPatchViolation.TOO_LONG,
          "El mensaje supera los " + MAX_MESSAGE + " caracteres"));
      return null;
    }
    return clean;
  }

  private static List<String> quickOptions(JsonNode root, List<CopilotPatchViolation> violations) {
    JsonNode node = root.get("quick_options");
    if (node == null || node.isNull()) {
      return List.of();
    }
    if (!node.isArray()) {
      violations.add(new CopilotPatchViolation("/quick_options", CopilotPatchViolation.INVALID_TYPE,
          "Tiene que ser un arreglo"));
      return List.of();
    }
    if (node.size() > MAX_QUICK_OPTIONS) {
      violations.add(new CopilotPatchViolation("/quick_options", CopilotPatchViolation.COUNT_OUT_OF_RANGE,
          "Entre 0 y " + MAX_QUICK_OPTIONS + " opciones"));
      return List.of();
    }
    var options = new ArrayList<String>();
    for (int i = 0; i < node.size(); i++) {
      String path = "/quick_options/" + i;
      JsonNode item = node.get(i);
      if (item == null || !item.isTextual()) {
        violations.add(new CopilotPatchViolation(path, CopilotPatchViolation.INVALID_TYPE,
            "Cada opción tiene que ser texto"));
        continue;
      }
      String clean = NUMBERING.matcher(sanitize(item.asText(), false)).replaceFirst("");
      if (clean.isEmpty()) {
        violations.add(new CopilotPatchViolation(path, CopilotPatchViolation.REQUIRED, "La opción está vacía"));
      } else if (clean.length() > MAX_QUICK_OPTION) {
        violations.add(new CopilotPatchViolation(path, CopilotPatchViolation.TOO_LONG,
            "La opción supera los " + MAX_QUICK_OPTION + " caracteres"));
      } else {
        options.add(clean);
      }
    }
    return options;
  }

  /**
   * Una etapa sugerida que no existe se descarta con aviso; el aviso no repite
   * el texto del modelo.
   * @param root respuesta del modelo ya parseada
   * @param warnings avisos del parseo, donde se anota el descarte
   * @return la etapa sugerida, o null si no hay una válida
   */
  private static CopilotStage stage(JsonNode root, List<String> warnings) {
    JsonNode node = root.get("stage_suggestion");
    if (node == null || node.isNull()) {
      return null;
    }
    CopilotStage stage = node.isTextual() ? parseStage(node.asText().strip()) : null;
    if (stage != null) {
      return stage;
    }
    warnings.add("stage_suggestion descartada: no es una etapa válida");
    return null;
  }

  /**
   * @param name nombre de la etapa tal como lo mandó el modelo
   * @return la etapa con ese nombre, o null si no existe
   */
  private static CopilotStage parseStage(String name) {
    return Arrays.stream(CopilotStage.values())
        .filter(stage -> stage.name().equals(name))
        .findFirst()
        .orElse(null);
  }

  /**
   * Quita caracteres de control, enlaces, URLs y etiquetas HTML, y normaliza
   * los espacios.
   * @param text texto del modelo
   * @param multiline si puede tener saltos de línea (el mensaje sí, las
   * opciones no)
   * @return el texto saneado, sin espacios sobrantes
   */
  static String sanitize(String text, boolean multiline) {
    String clean = multiline ? text : LINE_BREAK.matcher(text).replaceAll(" ");
    clean = CONTROL.matcher(clean).replaceAll("");
    clean = MARKDOWN_LINK.matcher(clean).replaceAll("$1");
    clean = HTML.matcher(clean).replaceAll("");
    clean = URL.matcher(clean).replaceAll("");
    clean = SPACES.matcher(clean).replaceAll(" ");
    return clean.strip();
  }
}

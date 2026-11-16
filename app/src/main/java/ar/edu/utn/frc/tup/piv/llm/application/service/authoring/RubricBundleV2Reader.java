package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleKind;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleSkill;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleValidation;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricAnchor;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricAnchors;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricBundleV2;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricBundleV2.Dimension;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricBundleV2.GoldenCase;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricSpecs;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillPromptSection;
import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/** Lee un bundle de esquema 2 y junta todos sus errores y avisos con la ruta
 * JSON pointer de cada uno. Las reglas de texto y de notas son las de la v1;
 * cambian la clave de las dimensiones, los pesos (se normalizan), la forma de
 * las skills y los campos ajenos (avisos, no errores). */
final class RubricBundleV2Reader {
  /** Campos admitidos en la raíz. */
  static final Set<String> ROOT_FIELDS = Set.of("schema_version", "kind", "challenge_id", "context",
      "teacher_prompt", "skills", "dimensions", "golden_cases", "provenance");
  /** Campos obligatorios de la raíz. */
  static final Set<String> REQUIRED_ROOT = Set.of("schema_version", "kind", "dimensions", "golden_cases");
  /** Campos de una dimensión. */
  static final Set<String> DIMENSION_FIELDS = Set.of("key", "name", "weight", "description", "levels");
  /** Campos obligatorios de una dimensión. */
  static final Set<String> REQUIRED_DIMENSION = Set.of("key", "name", "weight", "description", "levels");
  /** Campos de los niveles de una dimensión. */
  static final Set<String> LEVEL_FIELDS = Set.of("low", "medium", "high");
  /** Campos de un nivel. */
  static final Set<String> ANCHOR_FIELDS = Set.of("behavior", "example", "reference_score");
  /** Campos de un caso. */
  static final Set<String> CASE_FIELDS = Set.of("level_hint", "transcript", "reference_scores",
      "score_justifications", "score_source", "challenge_context");
  /** Campos obligatorios de un caso. */
  static final Set<String> REQUIRED_CASE = Set.of("transcript", "reference_scores");
  /** Campos de un turno. */
  static final Set<String> TURN_FIELDS = Set.of("role", "content");
  /** Campos de una referencia al catálogo. */
  static final Set<String> CATALOG_FIELDS = Set.of("key");
  /** Campos de una skill en línea. */
  static final Set<String> INLINE_FIELDS = Set.of("name", "markdown");
  /** Largo máximo de una clave de dimensión, igual que la v1. */
  static final int MAX_KEY = 40;
  /** Largo máximo del nombre de una dimensión. */
  static final int MAX_NAME = 120;
  /** Largo máximo de la descripción de una dimensión. */
  static final int MAX_DESCRIPTION = 1000;
  /** Largo máximo de la conducta y del ejemplo de un nivel. */
  static final int MAX_ANCHOR_TEXT = 1000;
  /** Nota de referencia por defecto del nivel bajo (plantilla institucional, V13/V14). */
  static final int DEFAULT_LOW_SCORE = 25;
  /** Nota de referencia por defecto del nivel medio (plantilla institucional, V13/V14). */
  static final int DEFAULT_MEDIUM_SCORE = 60;
  /** Nota de referencia por defecto del nivel alto (plantilla institucional, V13/V14). */
  static final int DEFAULT_HIGH_SCORE = 90;
  /** Aviso: el nivel no trae nota de referencia y se usa la por defecto. */
  static final String REFERENCE_SCORE_DEFAULTED = "REFERENCE_SCORE_DEFAULTED";
  /** Largo máximo de un valor de contexto. */
  static final int MAX_CONTEXT_VALUE = 2000;
  /** Largo máximo del enunciado del desafío en un caso. */
  static final int MAX_CHALLENGE_CONTEXT = 4000;
  /** Largo máximo de la clave de una skill del catálogo. */
  static final int MAX_SKILL_KEY = 120;
  /** Largo máximo del nombre de una skill en línea. */
  static final int MAX_SKILL_NAME = 120;
  /** Forma de la clave de una dimensión: snake_case, de 2 a 40 caracteres. */
  static final Pattern DIMENSION_KEY = Pattern.compile("[a-z0-9_]{2,40}");
  /** Forma canónica de un UUID. */
  static final Pattern UUID_TEXT = Pattern.compile(
      "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");
  /** El desafío es obligatorio con CHALLENGE. */
  static final String CHALLENGE_ID_REQUIRED = "CHALLENGE_ID_REQUIRED";
  /** Con COURSE no va challenge_id. */
  static final String CHALLENGE_ID_NOT_ALLOWED = "CHALLENGE_ID_NOT_ALLOWED";
  /** Una skill trae las dos formas o ninguna. */
  static final String SKILL_SHAPE = "SKILL_SHAPE";
  /** Dos dimensiones con la misma clave. */
  static final String KEYS_DUPLICATED = "KEYS_DUPLICATED";
  /** Los pesos no sumaban 100 y se normalizaron. */
  static final String WEIGHTS_NORMALIZED = "WEIGHTS_NORMALIZED";
  /** Un caso no trae score_source y se toma como del docente. */
  static final String SCORE_SOURCE_MISSING = "SCORE_SOURCE_MISSING";
  /** Suma de markdown de skills en línea por encima del tope. */
  private static final int MAX_SKILLS_MARKDOWN = RubricBundleV2.MAX_SKILLS_MARKDOWN;
  /** Cien, el total de los pesos. */
  private static final BigDecimal ONE_HUNDRED = BigDecimal.valueOf(100);

  private RubricBundleV2Reader() {
  }

  /** Dimensiones leídas: las válidas y las claves que se pudieron leer, aunque
   * la dimensión tuviera otros errores.
   * @param valid dimensiones armadas, con pesos normalizados si correspondía
   * @param keys claves de las dimensiones, para revisar las notas de los casos
   */
  private record Dimensions(List<Dimension> valid, List<String> keys) { }

  /** @param root objeto del bundle, ya identificado como esquema 2
   * @return el resultado con todos los errores y avisos */
  static BundleValidation read(JsonNode root) {
    BundleIssues issues = new BundleIssues();
    JsonNode bundle = issues.object("", root, ROOT_FIELDS);
    if (bundle == null) {
      return issues.result(null);
    }
    BundleKind kind = kind(issues, bundle.get("kind"));
    UUID challengeId = challengeId(issues, bundle.get("challenge_id"), kind);
    Map<String, String> context = context(issues, bundle.get("context"));
    String teacherPrompt = issues.optionalText(bundle.get("teacher_prompt"), "/teacher_prompt",
        RubricBundleV2.MAX_TEACHER_PROMPT);
    List<BundleSkill> skills = skills(issues, bundle.get("skills"));
    Dimensions dimensions = dimensions(issues, bundle.get("dimensions"));
    List<GoldenCase> cases = RubricBundleV2CasesReader.read(issues, bundle.get("golden_cases"), dimensions.keys());
    if (kind == null || issues.errorCount() > 0) {
      return issues.result(null);
    }
    return issues.result(new RubricBundleV2(kind, challengeId, context, teacherPrompt, skills,
        dimensions.valid(), cases));
  }

  private static BundleKind kind(BundleIssues issues, JsonNode node) {
    if (node == null || node.isNull()) {
      issues.error("/kind", BundleReader.REQUIRED, "Falta 'kind': tiene que ser COURSE (curso) o CHALLENGE (desafío)");
      return null;
    }
    if (node.isTextual()) {
      for (BundleKind candidate : BundleKind.values()) {
        if (candidate.name().equals(node.asText())) {
          return candidate;
        }
      }
    }
    issues.error("/kind", BundleReader.INVALID_VALUE,
        "'kind' tiene que ser COURSE o CHALLENGE; llegó " + node.toString());
    return null;
  }

  private static UUID challengeId(BundleIssues issues, JsonNode node, BundleKind kind) {
    boolean present = node != null && !node.isNull();
    if (kind == BundleKind.CHALLENGE && !present) {
      issues.error("/challenge_id", CHALLENGE_ID_REQUIRED,
          "Con kind CHALLENGE, challenge_id es obligatorio: el UUID del desafío");
      return null;
    }
    if (kind == BundleKind.COURSE && present) {
      issues.error("/challenge_id", CHALLENGE_ID_NOT_ALLOWED,
          "Con kind COURSE no va challenge_id: quitalo, o cambiá kind a CHALLENGE");
      return null;
    }
    if (!present) {
      return null;
    }
    if (!node.isTextual() || !UUID_TEXT.matcher(node.asText()).matches()) {
      issues.error("/challenge_id", BundleReader.INVALID_VALUE,
          "challenge_id tiene que ser un UUID, por ejemplo 3f2b8c1e-4d5a-4b6c-8d7e-9f0a1b2c3d4e");
      return null;
    }
    return UUID.fromString(node.asText());
  }

  private static Map<String, String> context(BundleIssues issues, JsonNode node) {
    Map<String, String> context = new LinkedHashMap<>();
    if (node == null || node.isNull()) {
      return context;
    }
    if (!node.isObject()) {
      issues.error("/context", BundleReader.INVALID_TYPE, "Tiene que ser un objeto con datos en texto");
      return context;
    }
    node.fields().forEachRemaining(entry -> {
      String path = BundleIssues.pointer("/context", entry.getKey());
      JsonNode value = entry.getValue();
      if (!value.isTextual()) {
        issues.error(path, BundleReader.INVALID_TYPE, "Tiene que ser texto");
      } else if (value.asText().length() > MAX_CONTEXT_VALUE) {
        issues.error(path, BundleReader.TOO_LONG,
            "Tiene que tener como máximo " + MAX_CONTEXT_VALUE + " caracteres");
      } else {
        context.put(entry.getKey(), value.asText());
      }
    });
    return context;
  }

  private static List<BundleSkill> skills(BundleIssues issues, JsonNode node) {
    List<BundleSkill> skills = new ArrayList<>();
    if (node == null || node.isNull()) {
      return skills;
    }
    if (!node.isArray()) {
      issues.error("/skills", BundleReader.INVALID_TYPE, "Tiene que ser una lista");
      return skills;
    }
    int inlineChars = 0;
    for (int i = 0; i < node.size(); i++) {
      String path = BundleIssues.pointer("/skills", String.valueOf(i));
      JsonNode item = node.get(i);
      if (!item.isObject()) {
        issues.error(path, BundleReader.INVALID_TYPE, "Cada skill tiene que ser un objeto");
        continue;
      }
      boolean catalog = item.has("key");
      boolean inline = item.has("name") || item.has("markdown");
      if (catalog == inline) {
        issues.error(path, SKILL_SHAPE, catalog
            ? "La skill trae 'key' y además 'name' o 'markdown': dejá 'key' (catálogo) o 'name' y 'markdown' (en línea)"
            : "La skill no trae 'key' ni 'name' y 'markdown': poné una referencia al catálogo o una skill en línea");
        continue;
      }
      if (catalog) {
        issues.object(path, item, CATALOG_FIELDS);
        String key = issues.requiredText(item.get("key"), path + "/key", MAX_SKILL_KEY);
        if (key != null) {
          skills.add(new BundleSkill.CatalogRef(key));
        }
      } else {
        issues.object(path, item, INLINE_FIELDS);
        JsonNode markdownNode = item.get("markdown");
        if (markdownNode != null && markdownNode.isTextual()) {
          inlineChars += markdownNode.asText().length();
        }
        String name = issues.requiredText(item.get("name"), path + "/name", MAX_SKILL_NAME);
        String markdown = skillMarkdown(issues, path, name, markdownNode);
        if (name != null && markdown != null) {
          skills.add(new BundleSkill.Inline(name, markdown));
        }
      }
    }
    if (inlineChars > MAX_SKILLS_MARKDOWN) {
      issues.error("/skills", BundleReader.OUT_OF_RANGE, "Las skills en línea suman " + inlineChars
          + " caracteres de markdown; el máximo es " + MAX_SKILLS_MARKDOWN);
    }
    return skills;
  }

  /** Una skill en línea que supera el tope por skill se rechaza con su nombre y el tope.
   * @param issues acumulador de errores del bundle
   * @param path ruta de la skill
   * @param name nombre ya validado, o null si no vino
   * @param markdownNode Markdown de la skill, o null
   * @return el Markdown si entra; null si falta o no entra */
  private static String skillMarkdown(BundleIssues issues, String path, String name,
      JsonNode markdownNode) {
    if (markdownNode != null && markdownNode.isTextual()) {
      int chars = SkillPromptSection.skillChars(markdownNode.asText());
      if (chars > RubricBundleV2.MAX_SKILL_MARKDOWN) {
        issues.error(path + "/markdown", BundleReader.TOO_LONG, "La skill "
            + (name == null ? "sin nombre" : name) + " tiene " + chars
            + " caracteres; el máximo es " + RubricBundleV2.MAX_SKILL_MARKDOWN);
        return null;
      }
    }
    return issues.requiredText(markdownNode, path + "/markdown", RubricBundleV2.MAX_SKILL_MARKDOWN);
  }

  private static Dimensions dimensions(BundleIssues issues, JsonNode node) {
    JsonNode items = issues.array("/dimensions", node, 1, RubricSpecs.MAX_DIMENSIONS, "dimensiones");
    if (items == null) {
      return new Dimensions(List.of(), List.of());
    }
    int start = issues.errorCount();
    List<Dimension> valid = new ArrayList<>();
    List<String> keys = new ArrayList<>();
    Set<String> seen = new HashSet<>();
    for (int i = 0; i < items.size(); i++) {
      String path = BundleIssues.pointer("/dimensions", String.valueOf(i));
      int before = issues.errorCount();
      JsonNode item = issues.object(path, items.get(i), DIMENSION_FIELDS);
      if (item == null) {
        continue;
      }
      String key = dimensionKey(issues, item.get("key"), path + "/key");
      if (key != null && !seen.add(key)) {
        issues.error(path + "/key", KEYS_DUPLICATED,
            "La clave '" + key + "' está repetida: cada dimensión necesita una clave distinta");
        key = null;
      }
      if (key != null) {
        keys.add(key);
      }
      String name = issues.requiredText(item.get("name"), path + "/name", MAX_NAME);
      String description = issues.requiredText(item.get("description"), path + "/description", MAX_DESCRIPTION);
      BigDecimal weight = weight(issues, item.get("weight"), path + "/weight");
      RubricAnchors anchors = levels(issues, item.get("levels"), path + "/levels", key);
      if (issues.errorCount() > before) {
        continue;
      }
      valid.add(new Dimension(key, BundleReader.clean(name), weight, BundleReader.clean(description), anchors));
    }
    if (issues.errorCount() > start) {
      return new Dimensions(valid, keys);
    }
    return new Dimensions(normalized(issues, valid), keys);
  }

  private static String dimensionKey(BundleIssues issues, JsonNode node, String path) {
    String key = issues.requiredText(node, path, MAX_KEY);
    if (key == null) {
      return null;
    }
    if (!DIMENSION_KEY.matcher(key).matches()) {
      issues.error(path, BundleReader.INVALID_VALUE,
          "La clave '" + key + "' usa solo minúsculas, dígitos o _ (de 2 a 40 caracteres)");
      return null;
    }
    return key;
  }

  private static BigDecimal weight(BundleIssues issues, JsonNode node, String path) {
    if (node == null || node.isNull()) {
      issues.error(path, BundleReader.REQUIRED, "Falta el peso");
      return null;
    }
    if (!node.isNumber()) {
      issues.error(path, BundleReader.INVALID_TYPE, "Tiene que ser un número");
      return null;
    }
    BigDecimal weight = node.decimalValue();
    if (weight.signum() <= 0) {
      issues.error(path, BundleReader.OUT_OF_RANGE,
          "El peso tiene que ser mayor que 0; llegó " + weight.stripTrailingZeros().toPlainString());
      return null;
    }
    return weight;
  }

  /** Si los pesos no suman 100, los escala a 100 con dos decimales y deja el
   * ajuste del redondeo en la última.
   * @param issues acumulador de avisos y errores del bundle
   * @param dimensions dimensiones con los pesos tal como llegaron
   * @return las dimensiones con pesos que suman 100 */
  private static List<Dimension> normalized(BundleIssues issues, List<Dimension> dimensions) {
    BigDecimal sum = dimensions.stream().map(Dimension::weight).reduce(BigDecimal.ZERO, BigDecimal::add);
    if (sum.compareTo(ONE_HUNDRED) == 0) {
      return dimensions;
    }
    issues.warn("/dimensions", WEIGHTS_NORMALIZED, "Los pesos suman " + sum.stripTrailingZeros().toPlainString()
        + " y se normalizaron a 100 (redondeo a 2 decimales; el ajuste queda en la última dimensión)");
    List<BigDecimal> scaled = new ArrayList<>();
    BigDecimal assigned = BigDecimal.ZERO;
    for (int i = 0; i < dimensions.size() - 1; i++) {
      BigDecimal weight = dimensions.get(i).weight().multiply(ONE_HUNDRED).divide(sum, 2, RoundingMode.HALF_UP);
      scaled.add(weight);
      assigned = assigned.add(weight);
    }
    scaled.add(ONE_HUNDRED.subtract(assigned));
    List<Dimension> out = new ArrayList<>();
    for (int i = 0; i < dimensions.size(); i++) {
      Dimension dimension = dimensions.get(i);
      BigDecimal weight = scaled.get(i);
      if (weight.signum() <= 0) {
        issues.error(BundleIssues.pointer(BundleIssues.pointer("/dimensions", String.valueOf(i)), "weight"),
            BundleReader.OUT_OF_RANGE, "El peso de '" + dimension.key() + "' queda en 0 al normalizar: subilo");
      }
      out.add(new Dimension(dimension.key(), dimension.name(), weight, dimension.description(),
          dimension.anchors()));
    }
    return out;
  }

  /** Los tres niveles son obligatorios: publicar y calibrar los exigen. */
  private static RubricAnchors levels(BundleIssues issues, JsonNode node, String path, String key) {
    String dimension = key == null ? "sin clave" : key;
    String missing = "La dimensión '" + dimension
        + "' necesita los tres niveles (bajo, medio y alto), cada uno con conducta y ejemplo";
    if (node == null || node.isNull()) {
      issues.error(path, BundleReader.REQUIRED, missing);
      return null;
    }
    JsonNode levels = issues.object(path, node, LEVEL_FIELDS);
    if (levels == null) {
      return null;
    }
    int before = issues.errorCount();
    RubricAnchor low = anchor(issues, levels.get("low"), path + "/low", "bajo de '" + dimension + "'",
        DEFAULT_LOW_SCORE, missing);
    RubricAnchor medium = anchor(issues, levels.get("medium"), path + "/medium", "medio de '" + dimension + "'",
        DEFAULT_MEDIUM_SCORE, missing);
    RubricAnchor high = anchor(issues, levels.get("high"), path + "/high", "alto de '" + dimension + "'",
        DEFAULT_HIGH_SCORE, missing);
    if (issues.errorCount() > before) {
      return null;
    }
    if (low.referenceScore() >= medium.referenceScore() || medium.referenceScore() >= high.referenceScore()) {
      issues.error(path, BundleLevelsReader.LEVELS_NOT_ORDERED,
          "Las notas de los niveles tienen que cumplir bajo < medio < alto");
      return null;
    }
    return new RubricAnchors(low, medium, high);
  }

  private static RubricAnchor anchor(BundleIssues issues, JsonNode node, String path, String level,
      int defaultScore, String missing) {
    if (node == null || node.isNull()) {
      issues.error(path, BundleReader.REQUIRED, missing);
      return null;
    }
    JsonNode item = issues.object(path, node, ANCHOR_FIELDS);
    if (item == null) {
      return null;
    }
    int before = issues.errorCount();
    String behavior = issues.requiredText(item.get("behavior"), path + "/behavior", MAX_ANCHOR_TEXT);
    String example = issues.requiredText(item.get("example"), path + "/example", MAX_ANCHOR_TEXT);
    int score = referenceScore(issues, item.get("reference_score"), path + "/reference_score", level, defaultScore);
    if (issues.errorCount() > before) {
      return null;
    }
    return new RubricAnchor(BundleReader.clean(behavior), score, BundleReader.clean(example));
  }

  /** Sin nota de referencia se usa la de la plantilla institucional, con aviso. */
  private static int referenceScore(BundleIssues issues, JsonNode node, String path, String level,
      int defaultScore) {
    if (node == null || node.isNull()) {
      issues.warn(path, REFERENCE_SCORE_DEFAULTED, "Falta la nota de referencia del nivel " + level
          + ": se usa " + defaultScore + " (la plantilla institucional)");
      return defaultScore;
    }
    return issues.score(node, path, "La nota de referencia del nivel " + level);
  }
}

package ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleKind;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.GoldenSetProposalInput;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.TargetScorePlan;
import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

// Clave de dimensión: regla del bundle v2 ([a-z0-9_]{2,40}). Las claves de
// niveles, notas y objetivos se validan en orden contra las dimensiones del
// borrador y las que crean o quitan las operaciones anteriores del parche.
/**
 * Convierte el arreglo {@code patch} del modelo o del docente en operaciones
 * tipadas. Lo que no encaja queda como violación con su ruta; una operación
 * desconocida nunca se ignora en silencio.
 */
public final class CopilotPatchParser {

  /** Largo máximo del nombre de una dimensión o de una skill. */
  public static final int MAX_NAME = 120;
  /** Largo máximo del criterio de una dimensión. */
  public static final int MAX_DESCRIPTION = 1000;
  /** Largo máximo de una skill en línea (tope de rubric-bundle-v2, 4000). */
  public static final int MAX_MARKDOWN = 4000;
  /**
   * Largo máximo de la conducta y del ejemplo de un nivel (tope de
   * rubric-bundle-v2, 1000).
   */
  public static final int MAX_LEVEL = 1000;
  /** Largo máximo de las instrucciones del docente. */
  public static final int MAX_TEACHER_PROMPT = 8000;
  /**
   * Largo máximo de texto general (mensajes y campos libres no listados
   * arriba).
   */
  public static final int MAX_TEXT = 2000;
  /** Largo máximo de una clave de skill del catálogo. */
  public static final int MAX_SKILL_KEY = 120;
  /** Cantidad máxima de operaciones en un parche. */
  public static final int MAX_OPS = 20;
  /** Cantidad mínima y máxima de casos en un pedido de generación. */
  public static final int MIN_CASES_REQUEST = 1;
  /** @see #MIN_CASES_REQUEST */
  public static final int MAX_CASES_REQUEST = 12;
  /** Cota de pesos y notas. */
  private static final int SCORE_MIN = 0;
  /** Cota superior de pesos y notas. */
  private static final int SCORE_MAX = 100;
  /** Formato de clave de dimensión del bundle v2. */
  static final Pattern DIMENSION_KEY = Pattern.compile("[a-z0-9_]{2,40}");

  /** Ruta raíz del parche en los errores. */
  private static final String PATCH = "/patch";
  /** Nombre del campo de clave en el JSON. */
  private static final String KEY = "key";
  /** Idiomas de las explicaciones del modo de acompañamiento. */
  private static final Set<String> GUIDE_LANGUAGES = Set.of("es", "en", "pt");

  private CopilotPatchParser() {
  }

  /**
   * Resultado del parseo: las operaciones válidas y las violaciones. Si hay
   * violaciones, el parche no se aplica.
   * @param ops operaciones válidas en el orden recibido
   * @param violations motivos de rechazo con su ruta
   */
  public record Parsed(List<CopilotPatchOp> ops, List<CopilotPatchViolation> violations) {

    /** Copia defensiva de las listas. */
    public Parsed {
      ops = List.copyOf(ops);
      violations = List.copyOf(violations);
    }

    /** @return si el parche no tuvo violaciones */
    public boolean valid() {
      return violations.isEmpty();
    }
  }

  /**
   * Parsea el parche.
   * @param patch arreglo JSON de operaciones; puede ser null
   * @param dimensionKeys claves de las dimensiones del borrador, para validar
   * las notas y los objetivos
   * @return operaciones y violaciones
   */
  public static Parsed parse(JsonNode patch, Set<String> dimensionKeys) {
    return parse(patch, dimensionKeys, Map.of());
  }

  /**
   * Parsea el parche con las anclas del borrador.
   * @param patch arreglo JSON de operaciones; puede ser null
   * @param dimensionKeys claves de las dimensiones del borrador
   * @param anchors notas de las anclas por clave, para los objetivos de los
   * casos pedidos sin objetivos; sin clave, las por defecto
   * @return operaciones y violaciones
   */
  public static Parsed parse(JsonNode patch, Set<String> dimensionKeys, Map<String, List<Integer>> anchors) {
    var ops = new ArrayList<CopilotPatchOp>();
    var violations = new ArrayList<CopilotPatchViolation>();
    if (patch == null || !patch.isArray()) {
      violations.add(new CopilotPatchViolation(PATCH, CopilotPatchViolation.NOT_ARRAY,
          "El parche tiene que ser un arreglo"));
      return new Parsed(ops, violations);
    }
    if (patch.size() > MAX_OPS) {
      violations.add(new CopilotPatchViolation(PATCH, CopilotPatchViolation.COUNT_OUT_OF_RANGE,
          "Demasiadas operaciones en un solo parche"));
      return new Parsed(ops, violations);
    }
    Set<String> known = dimensionKeys == null ? new HashSet<>() : new HashSet<>(dimensionKeys);
    var reader = new Reader(violations, anchors == null ? Map.of() : anchors);
    for (int i = 0; i < patch.size(); i++) {
      reader.begin(PATCH + "/" + i);
      CopilotPatchOp op = reader.op(patch.get(i), known);
      if (op != null && reader.clean()) {
        ops.add(op);
        trackDimensions(op, known);
      }
    }
    return new Parsed(ops, violations);
  }

  // El parche se valida en orden: cada operación ve las dimensiones que dejaron
  // las anteriores (un upsert las crea, un remove las quita).
  private static void trackDimensions(CopilotPatchOp op, Set<String> known) {
    if (op instanceof CopilotPatchOp.UpsertDimension upsert) {
      known.add(upsert.key());
    } else if (op instanceof CopilotPatchOp.RemoveDimension remove) {
      known.remove(remove.key());
    }
  }

  /**
   * Lee una operación y acumula sus violaciones con la ruta de la operación.
   */
  private static final class Reader {
    /** Lista compartida donde se acumulan las violaciones. */
    private final List<CopilotPatchViolation> violations;
    /** Notas de las anclas del borrador por clave de dimensión. */
    private final Map<String, List<Integer>> anchors;
    /** Ruta de la operación leída. */
    private String base;
    /** Cantidad de violaciones antes de leer la operación. */
    private int before;
    /**
     * Lector de campos, compartido por los lectores de dimensiones y de casos.
     */
    private final Fields f = new Fields(this);
    /** Lector de operaciones de dimensiones. */
    private final DimensionReader dims = new DimensionReader(this);
    /** Lector de operaciones de casos. */
    private final CaseReader cases = new CaseReader(this);

    /** @param sink lista donde se acumulan las violaciones
     * @param draftAnchors notas de las anclas del borrador por clave */
    Reader(List<CopilotPatchViolation> sink, Map<String, List<Integer>> draftAnchors) {
      this.violations = sink;
      this.anchors = draftAnchors;
    }

    /** @param prefix ruta de la operación, por ejemplo /patch/0 */
    void begin(String prefix) {
      this.base = prefix;
      this.before = violations.size();
    }

    boolean clean() {
      return violations.size() == before;
    }

    String at(String field) {
      return base + "/" + field;
    }

    void add(String field, String code, String message) {
      violations.add(new CopilotPatchViolation(at(field), code, message));
    }

    CopilotPatchOp op(JsonNode node, Set<String> known) {
      if (node == null || !node.isObject()) {
        violations.add(new CopilotPatchViolation(base, CopilotPatchViolation.INVALID_TYPE,
            "Cada operación tiene que ser un objeto"));
        return null;
      }
      JsonNode opNode = node.get("op");
      if (opNode == null || !opNode.isTextual()) {
        add("op", CopilotPatchViolation.REQUIRED, "Falta la operación");
        return null;
      }
      return switch (opNode.asText()) {
        case "set_scope" -> dims.scopeOp(node);
        case "upsert_dimension" -> dims.upsertDimension(node);
        case "set_levels" -> dims.levelsOp(node, known);
        case "remove_dimension" -> dims.removeDimension(node);
        case "set_teacher_prompt" -> dims.teacherPromptOp(node);
        case "select_skill" -> dims.selectSkill(node);
        case "attach_skill_markdown" -> dims.attachSkillMarkdown(node);
        case "remove_skill" -> dims.removeSkill(node);
        case "request_cases" -> cases.requestCases(node, known);
        case "set_case_note" -> cases.caseNoteOp(node, known);
        case "confirm_case_notes" -> cases.caseOnly(node, "confirm_case_notes");
        case "skip_rehearsal" -> cases.caseOnly(node, "skip_rehearsal");
        case "approve_summary" -> new CopilotPatchOp.ApproveSummary();
        case "set_skills_decision" -> cases.skillsDecisionOp(node);
        case "set_guide_mode" -> cases.guideModeOp(node);
        default -> {
          add("op", CopilotPatchViolation.UNKNOWN_OP, "Operación fuera de la lista permitida");
          yield null;
        }
      };
    }
  }

  /** Lee los campos de una operación y valida su forma. */
  private static final class Fields {
    /** Lector de la operación en curso. */
    private final Reader r;

    Fields(Reader reader) {
      this.r = reader;
    }

    Integer caseIndex(JsonNode node, String field) {
      JsonNode value = node.get(field);
      if (value == null || !value.isIntegralNumber()) {
        r.add(field, CopilotPatchViolation.INVALID_TYPE, "Tiene que ser un índice entero");
        return null;
      }
      if (value.intValue() < 0) {
        r.add(field, CopilotPatchViolation.OUT_OF_RANGE, "El índice no puede ser negativo");
        return null;
      }
      return value.intValue();
    }

    String key(JsonNode node, String field) {
      String key = text(node, field, MAX_NAME, true);
      if (key == null) {
        return null;
      }
      if (!DIMENSION_KEY.matcher(key).matches()) {
        r.add(field, CopilotPatchViolation.INVALID_KEY, "La clave usa minúsculas, dígitos o _ (2 a 40)");
        return null;
      }
      return key;
    }

    String text(JsonNode node, String field, int max, boolean required) {
      JsonNode value = node.get(field);
      if (value == null || value.isNull()) {
        if (required) {
          r.add(field, CopilotPatchViolation.REQUIRED, "Falta el campo");
        }
        return null;
      }
      if (!value.isTextual()) {
        r.add(field, CopilotPatchViolation.INVALID_TYPE, "Tiene que ser texto");
        return null;
      }
      String text = value.asText().strip();
      if (text.isEmpty()) {
        if (required) {
          r.add(field, CopilotPatchViolation.REQUIRED, "No puede estar vacío");
        }
        return null;
      }
      if (text.length() > max) {
        r.add(field, CopilotPatchViolation.TOO_LONG, "Supera el largo máximo de " + max);
        return null;
      }
      return text;
    }

    BigDecimal weight(JsonNode node, String field) {
      JsonNode value = node.get(field);
      if (value == null || value.isNull()) {
        return null;
      }
      if (!value.isNumber()) {
        r.add(field, CopilotPatchViolation.INVALID_TYPE, "Tiene que ser un número");
        return null;
      }
      BigDecimal weight = value.decimalValue();
      if (weight.compareTo(BigDecimal.valueOf(SCORE_MIN)) < 0 || weight.compareTo(BigDecimal.valueOf(SCORE_MAX)) > 0) {
        r.add(field, CopilotPatchViolation.OUT_OF_RANGE, "El peso tiene que estar entre 0 y 100");
        return null;
      }
      return weight;
    }

    UUID uuid(JsonNode node, String field) {
      JsonNode value = node.get(field);
      if (value == null || value.isNull()) {
        return null;
      }
      if (!value.isTextual()) {
        r.add(field, CopilotPatchViolation.INVALID_TYPE, "Tiene que ser un UUID o null");
        return null;
      }
      try {
        return UUID.fromString(value.asText());
      } catch (IllegalArgumentException invalid) {
        r.add(field, CopilotPatchViolation.INVALID_VALUE, "No es un UUID válido");
        return null;
      }
    }

    boolean bool(JsonNode node, String field, boolean fallback) {
      JsonNode value = node.get(field);
      if (value == null || value.isNull()) {
        return fallback;
      }
      if (!value.isBoolean()) {
        r.add(field, CopilotPatchViolation.INVALID_TYPE, "Tiene que ser true o false");
        return fallback;
      }
      return value.booleanValue();
    }
  }


  /** Lee las operaciones de alcance, dimensiones, instrucciones y skills. */
  private static final class DimensionReader {
    /** Lector de la operación en curso. */
    private final Reader r;
    /** Lector de campos. */
    private final Fields f;

    DimensionReader(Reader reader) {
      this.r = reader;
      this.f = reader.f;
    }

    CopilotPatchOp scopeOp(JsonNode node) {
      String kindText = f.text(node, "kind", MAX_NAME, true);
      BundleKind kind = null;
      if (kindText != null) {
        kind = switch (kindText) {
          case "COURSE" -> BundleKind.COURSE;
          case "CHALLENGE" -> BundleKind.CHALLENGE;
          default -> {
            r.add("kind", CopilotPatchViolation.INVALID_VALUE, "Tiene que ser COURSE o CHALLENGE");
            yield null;
          }
        };
      }
      UUID challengeId = f.uuid(node, "challenge_id");
      boolean ownRubric = f.bool(node, "own_rubric", false);
      return kind == null || !r.clean() ? null : new CopilotPatchOp.SetScope(kind, challengeId, ownRubric);
    }

    CopilotPatchOp upsertDimension(JsonNode node) {
      String key = f.key(node, KEY);
      String name = f.text(node, "name", MAX_NAME, false);
      BigDecimal weight = f.weight(node, "weight");
      String description = f.text(node, "description", MAX_DESCRIPTION, false);
      return key == null || !r.clean() ? null
          : new CopilotPatchOp.UpsertDimension(key, name, weight, description);
    }

    /**
     * Operación {@code set_levels}: clave conocida y al menos un nivel. El
     * {@code reference_score} que llegue se ignora sin violación: lo fija el
     * código.
     * @param node operación del parche
     * @param known claves de las dimensiones del borrador
     * @return la operación, o null si hay violaciones
     */
    CopilotPatchOp levelsOp(JsonNode node, Set<String> known) {
      String key = f.key(node, KEY);
      if (key != null && !known.contains(key)) {
        r.add(KEY, CopilotPatchViolation.UNKNOWN_DIMENSION, "Dimensión que no existe en el borrador");
      }
      boolean any = Arrays.stream(CopilotLevel.values()).anyMatch(level -> node.has(level.jsonKey()));
      if (!any) {
        r.violations.add(new CopilotPatchViolation(r.base, CopilotPatchViolation.REQUIRED,
            "Enviá al menos un nivel: low, medium o high"));
      }
      CopilotPatchOp.LevelText low = level(node, CopilotLevel.LOW);
      CopilotPatchOp.LevelText medium = level(node, CopilotLevel.MEDIUM);
      CopilotPatchOp.LevelText high = level(node, CopilotLevel.HIGH);
      return key == null || !r.clean() || !any ? null : new CopilotPatchOp.SetLevels(key, low, medium, high);
    }

    /**
     * Lee un nivel con su ruta exacta ({@code /patch/<n>/low/behavior}). Un
     * nivel ausente no es error: el parche puede traer uno solo.
     * @param node operación del parche
     * @param level nivel a leer
     * @return el texto del nivel, o null si no llega o tiene errores
     */
    private CopilotPatchOp.LevelText level(JsonNode node, CopilotLevel level) {
      JsonNode value = node.get(level.jsonKey());
      if (value == null || value.isNull()) {
        return null;
      }
      String outer = r.base;
      r.base = outer + "/" + level.jsonKey();
      try {
        if (!value.isObject()) {
          r.violations.add(new CopilotPatchViolation(r.base, CopilotPatchViolation.INVALID_TYPE,
              "Tiene que ser un objeto con behavior y example"));
          return null;
        }
        String behavior = f.text(value, "behavior", MAX_LEVEL, true);
        String example = f.text(value, "example", MAX_LEVEL, true);
        return behavior == null || example == null ? null : new CopilotPatchOp.LevelText(behavior, example);
      } finally {
        r.base = outer;
      }
    }

    CopilotPatchOp removeDimension(JsonNode node) {
      String key = f.key(node, KEY);
      return key == null || !r.clean() ? null : new CopilotPatchOp.RemoveDimension(key);
    }

    CopilotPatchOp teacherPromptOp(JsonNode node) {
      String text = f.text(node, "text", MAX_TEACHER_PROMPT, true);
      return text == null || !r.clean() ? null : new CopilotPatchOp.SetTeacherPrompt(text);
    }

    CopilotPatchOp selectSkill(JsonNode node) {
      String key = f.text(node, KEY, MAX_SKILL_KEY, true);
      return key == null || !r.clean() ? null : new CopilotPatchOp.SelectSkill(key);
    }

    CopilotPatchOp attachSkillMarkdown(JsonNode node) {
      String name = f.text(node, "name", MAX_NAME, true);
      String markdown = f.text(node, "markdown", MAX_MARKDOWN, true);
      return name == null || markdown == null || !r.clean() ? null
          : new CopilotPatchOp.AttachSkillMarkdown(name, markdown);
    }

    // Exactamente uno de key (catálogo) o name (en línea).
    CopilotPatchOp removeSkill(JsonNode node) {
      String key = f.text(node, KEY, MAX_SKILL_KEY, false);
      String name = f.text(node, "name", MAX_NAME, false);
      if (r.clean() && (key == null) == (name == null)) {
        r.add(KEY, CopilotPatchViolation.REQUIRED, "Tiene que venir la clave o el nombre de la skill, solo uno");
        return null;
      }
      return !r.clean() ? null : new CopilotPatchOp.RemoveSkill(key, name);
    }

  }

  /** Lee las operaciones de casos, ensayos, resumen y decisión de skills. */
  private static final class CaseReader {
    /** Lector de la operación en curso. */
    private final Reader r;
    /** Lector de campos. */
    private final Fields f;

    CaseReader(Reader reader) {
      this.r = reader;
      this.f = reader.f;
    }

    CopilotPatchOp caseOnly(JsonNode node, String op) {
      Integer caseIndex = f.caseIndex(node, "case");
      if (caseIndex == null || !r.clean()) {
        return null;
      }
      return switch (op) {
        case "confirm_case_notes" -> new CopilotPatchOp.ConfirmCaseNotes(caseIndex);
        default -> new CopilotPatchOp.SkipRehearsal(caseIndex);
      };
    }

    CopilotPatchOp caseNoteOp(JsonNode node, Set<String> known) {
      Integer caseIndex = f.caseIndex(node, "case");
      String key = f.key(node, KEY);
      if (key != null && !known.contains(key)) {
        r.add(KEY, CopilotPatchViolation.UNKNOWN_DIMENSION, "Dimensión que no existe en el borrador");
      }
      JsonNode score = node.get("score");
      Integer value = null;
      if (score == null || !score.isIntegralNumber()) {
        r.add("score", CopilotPatchViolation.INVALID_TYPE, "Tiene que ser un entero");
      } else if (score.intValue() < SCORE_MIN || score.intValue() > SCORE_MAX) {
        r.add("score", CopilotPatchViolation.OUT_OF_RANGE, "Tiene que estar entre 0 y 100");
      } else {
        value = score.intValue();
      }
      return caseIndex == null || key == null || value == null || !r.clean() ? null
          : new CopilotPatchOp.SetCaseNote(caseIndex, key, value);
    }

    CopilotPatchOp skillsDecisionOp(JsonNode node) {
      JsonNode use = node.get("use_skills");
      JsonNode inherit = node.get("inherit");
      if (inherit != null && !inherit.isNull()) {
        // Desafío: volver a las skills del curso. Excluye a use_skills.
        if (!inherit.isBoolean() || !inherit.booleanValue() || use != null) {
          r.add("inherit", CopilotPatchViolation.INVALID_VALUE, "Solo inherit: true, sin use_skills");
          return null;
        }
        return new CopilotPatchOp.SetSkillsDecision(CopilotDraftMeta.SkillsDecision.INHERIT);
      }
      if (use == null || !use.isBoolean()) {
        r.add("use_skills", CopilotPatchViolation.INVALID_TYPE, "Tiene que ser true o false");
        return null;
      }
      return new CopilotPatchOp.SetSkillsDecision(use.booleanValue());
    }

    // Modo de acompañamiento: FIRST_TIME o DIRECT, con idioma opcional.
    CopilotPatchOp guideModeOp(JsonNode node) {
      JsonNode mode = node.get("mode");
      CopilotDraftMeta.GuideMode parsed = null;
      if (mode != null && mode.isTextual()) {
        for (CopilotDraftMeta.GuideMode candidate : CopilotDraftMeta.GuideMode.values()) {
          if (candidate.name().equals(mode.asText())) {
            parsed = candidate;
          }
        }
      }
      if (parsed == null) {
        r.add("mode", CopilotPatchViolation.INVALID_VALUE, "Tiene que ser FIRST_TIME o DIRECT");
        return null;
      }
      JsonNode lang = node.get("lang");
      if (lang != null && !lang.isNull() && !(lang.isTextual() && GUIDE_LANGUAGES.contains(lang.asText()))) {
        r.add("lang", CopilotPatchViolation.INVALID_VALUE, "Tiene que ser es, en o pt");
        return null;
      }
      return new CopilotPatchOp.SetGuideMode(parsed, lang == null || lang.isNull() ? null : lang.asText());
    }

    CopilotPatchOp requestCases(JsonNode node, Set<String> known) {
      JsonNode cases = node.get("cases");
      if (cases == null && !known.isEmpty()) {
        var targets = TargetScorePlan.planLevels(known.stream().sorted().toList(),
            GoldenSetProposalInput.DEFAULT_CASES, 0L, r.anchors);
        return new CopilotPatchOp.RequestCases(targets.stream()
            .map(CopilotPatchOp.CaseRequest::new).toList());
      }
      if (cases == null || !cases.isArray()) {
        r.add("cases", CopilotPatchViolation.REQUIRED, "Tiene que ser un arreglo de casos");
        return null;
      }
      if (cases.size() < MIN_CASES_REQUEST || cases.size() > MAX_CASES_REQUEST) {
        r.add("cases", CopilotPatchViolation.COUNT_OUT_OF_RANGE, "Entre 1 y 12 casos por pedido");
        return null;
      }
      var requests = new ArrayList<CopilotPatchOp.CaseRequest>();
      for (int c = 0; c < cases.size(); c++) {
        CopilotPatchOp.CaseRequest request = caseRequest(cases.get(c).get("targets"), c, known);
        if (request != null) {
          requests.add(request);
        }
      }
      return !r.clean() ? null : new CopilotPatchOp.RequestCases(requests);
    }

    /**
     * Objetivos de un caso, o null si el objetivo falta.
     * @param targets objetivos del caso
     * @param c índice del caso
     * @param known claves de dimensión conocidas
     * @return el pedido del caso, o null
     */
    private CopilotPatchOp.CaseRequest caseRequest(JsonNode targets, int c, Set<String> known) {
      String targetsBase = "cases/" + c + "/targets";
      if (targets == null || !targets.isObject() || targets.isEmpty()) {
        r.add(targetsBase, CopilotPatchViolation.REQUIRED, "Cada caso necesita al menos un objetivo");
        return null;
      }
      var map = new LinkedHashMap<String, Integer>();
      targets.fields().forEachRemaining(entry -> targetScore(entry, targetsBase, known, map));
      return new CopilotPatchOp.CaseRequest(map);
    }

    private void targetScore(Map.Entry<String, JsonNode> entry, String targetsBase, Set<String> known,
        Map<String, Integer> map) {
      String key = entry.getKey();
      JsonNode value = entry.getValue();
      String path = targetsBase + "/" + key;
      if (!known.contains(key)) {
        r.add(path, CopilotPatchViolation.UNKNOWN_DIMENSION, "Dimensión que no existe en el borrador");
      } else if (!value.isIntegralNumber()) {
        r.add(path, CopilotPatchViolation.INVALID_TYPE, "Tiene que ser un entero");
      } else if (value.intValue() < SCORE_MIN || value.intValue() > SCORE_MAX) {
        r.add(path, CopilotPatchViolation.OUT_OF_RANGE, "Tiene que estar entre 0 y 100");
      } else {
        map.put(key, value.intValue());
      }
    }
  }

}

package ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleKind;
import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/** Convierte el arreglo {@code patch} que devuelve el modelo (o que manda el docente) en operaciones tipadas.
 * Todo lo que no encaja queda como violación con su ruta; una operación desconocida nunca se ignora en silencio.
 * La clave de dimensión sigue la regla del bundle v2 ({@code [a-z0-9_]{2,40}}, como
 * {@code RubricBundleV2Reader}); las claves de las notas se validan contra las dimensiones del borrador. */
public final class CopilotPatchParser {

  /** Largo máximo del nombre de una dimensión o de una skill. */
  public static final int MAX_NAME = 120;
  /** Largo máximo del criterio de una dimensión. */
  public static final int MAX_DESCRIPTION = 1000;
  /** Largo máximo del Markdown de una skill en línea: el tope por skill de rubric-bundle-v2.schema.json (4000). */
  public static final int MAX_MARKDOWN = 4000;
  /** Largo máximo de las instrucciones del docente. */
  public static final int MAX_TEACHER_PROMPT = 8000;
  /** Largo máximo de texto general (mensajes y campos libres no listados arriba). */
  public static final int MAX_TEXT = 2000;
  /** Largo máximo de una clave de skill del catálogo. */
  public static final int MAX_SKILL_KEY = 120;
  /** Cantidad máxima de operaciones en un parche. */
  public static final int MAX_OPS = 20;
  /** Cantidad mínima y máxima de casos en un pedido de generación. */
  public static final int MIN_CASES_REQUEST = 1;
  /** @see #MIN_CASES_REQUEST */
  public static final int MAX_CASES_REQUEST = 5;
  /** Cota de pesos y notas. */
  private static final int SCORE_MIN = 0;
  /** Cota superior de pesos y notas. */
  private static final int SCORE_MAX = 100;
  /** Formato de clave de dimensión del bundle v2. */
  static final Pattern DIMENSION_KEY = Pattern.compile("[a-z0-9_]{2,40}");

  private static final String PATCH = "/patch";

  private CopilotPatchParser() {
  }

  /** Resultado del parseo: las operaciones válidas y las violaciones. Si hay violaciones, el parche no se aplica.
   * @param ops operaciones válidas en el orden recibido
   * @param violations motivos de rechazo con su ruta */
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

  /** Parsea el parche.
   * @param patch arreglo JSON de operaciones; puede ser null
   * @param dimensionKeys claves de las dimensiones del borrador, para validar las notas y los objetivos
   * @return operaciones y violaciones */
  public static Parsed parse(JsonNode patch, Set<String> dimensionKeys) {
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
    Set<String> known = dimensionKeys == null ? Set.of() : Set.copyOf(dimensionKeys);
    for (int i = 0; i < patch.size(); i++) {
      Reader reader = new Reader(PATCH + "/" + i, violations);
      CopilotPatchOp op = reader.op(patch.get(i), known);
      if (op != null && reader.clean()) {
        ops.add(op);
      }
    }
    return new Parsed(ops, violations);
  }

  /** Lector de una operación; acumula violaciones con la ruta de la operación. */
  private static final class Reader {
    private final String base;
    private final List<CopilotPatchViolation> violations;
    private final int before;

    Reader(String base, List<CopilotPatchViolation> violations) {
      this.base = base;
      this.violations = violations;
      this.before = violations.size();
    }

    boolean clean() {
      return violations.size() == before;
    }

    private String at(String field) {
      return base + "/" + field;
    }

    private void add(String field, String code, String message) {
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
        case "set_scope" -> setScope(node);
        case "upsert_dimension" -> upsertDimension(node);
        case "remove_dimension" -> removeDimension(node);
        case "set_teacher_prompt" -> setTeacherPrompt(node);
        case "select_skill" -> selectSkill(node);
        case "attach_skill_markdown" -> attachSkillMarkdown(node);
        case "request_cases" -> requestCases(node, known);
        case "set_case_note" -> setCaseNote(node, known);
        case "confirm_case_notes" -> caseOnly(node, "confirm_case_notes");
        case "skip_rehearsal" -> caseOnly(node, "skip_rehearsal");
        case "approve_summary" -> new CopilotPatchOp.ApproveSummary();
        case "set_skills_decision" -> setSkillsDecision(node);
        default -> {
          add("op", CopilotPatchViolation.UNKNOWN_OP, "Operación fuera de la lista permitida");
          yield null;
        }
      };
    }

    private CopilotPatchOp setScope(JsonNode node) {
      String kindText = text(node, "kind", MAX_NAME, true);
      BundleKind kind = null;
      if (kindText != null) {
        kind = switch (kindText) {
          case "COURSE" -> BundleKind.COURSE;
          case "CHALLENGE" -> BundleKind.CHALLENGE;
          default -> {
            add("kind", CopilotPatchViolation.INVALID_VALUE, "Tiene que ser COURSE o CHALLENGE");
            yield null;
          }
        };
      }
      UUID challengeId = uuid(node, "challenge_id");
      boolean ownRubric = bool(node, "own_rubric", false);
      return kind == null || !clean() ? null : new CopilotPatchOp.SetScope(kind, challengeId, ownRubric);
    }

    private CopilotPatchOp upsertDimension(JsonNode node) {
      String key = key(node, "key");
      String name = text(node, "name", MAX_NAME, false);
      BigDecimal weight = weight(node, "weight");
      String description = text(node, "description", MAX_DESCRIPTION, false);
      return key == null || !clean() ? null
          : new CopilotPatchOp.UpsertDimension(key, name, weight, description);
    }

    private CopilotPatchOp removeDimension(JsonNode node) {
      String key = key(node, "key");
      return key == null || !clean() ? null : new CopilotPatchOp.RemoveDimension(key);
    }

    private CopilotPatchOp setTeacherPrompt(JsonNode node) {
      String text = text(node, "text", MAX_TEACHER_PROMPT, true);
      return text == null || !clean() ? null : new CopilotPatchOp.SetTeacherPrompt(text);
    }

    private CopilotPatchOp selectSkill(JsonNode node) {
      String key = text(node, "key", MAX_SKILL_KEY, true);
      return key == null || !clean() ? null : new CopilotPatchOp.SelectSkill(key);
    }

    private CopilotPatchOp attachSkillMarkdown(JsonNode node) {
      String name = text(node, "name", MAX_NAME, true);
      String markdown = text(node, "markdown", MAX_MARKDOWN, true);
      return name == null || markdown == null || !clean() ? null
          : new CopilotPatchOp.AttachSkillMarkdown(name, markdown);
    }

    private CopilotPatchOp requestCases(JsonNode node, Set<String> known) {
      JsonNode cases = node.get("cases");
      if (cases == null || !cases.isArray()) {
        add("cases", CopilotPatchViolation.REQUIRED, "Tiene que ser un arreglo de casos");
        return null;
      }
      if (cases.size() < MIN_CASES_REQUEST || cases.size() > MAX_CASES_REQUEST) {
        add("cases", CopilotPatchViolation.COUNT_OUT_OF_RANGE, "Entre 1 y 5 casos por pedido");
        return null;
      }
      var requests = new ArrayList<CopilotPatchOp.CaseRequest>();
      for (int c = 0; c < cases.size(); c++) {
        JsonNode targets = cases.get(c).get("targets");
        String base = "cases/" + c + "/targets";
        if (targets == null || !targets.isObject() || targets.isEmpty()) {
          add(base, CopilotPatchViolation.REQUIRED, "Cada caso necesita al menos un objetivo");
          continue;
        }
        var map = new LinkedHashMap<String, Integer>();
        targets.fields().forEachRemaining(entry -> {
          String key = entry.getKey();
          JsonNode value = entry.getValue();
          if (!known.contains(key)) {
            add(base + "/" + key, CopilotPatchViolation.UNKNOWN_DIMENSION, "Dimensión que no existe en el borrador");
          } else if (!value.isIntegralNumber()) {
            add(base + "/" + key, CopilotPatchViolation.INVALID_TYPE, "Tiene que ser un entero");
          } else if (value.intValue() < SCORE_MIN || value.intValue() > SCORE_MAX) {
            add(base + "/" + key, CopilotPatchViolation.OUT_OF_RANGE, "Tiene que estar entre 0 y 100");
          } else {
            map.put(key, value.intValue());
          }
        });
        requests.add(new CopilotPatchOp.CaseRequest(map));
      }
      return !clean() ? null : new CopilotPatchOp.RequestCases(requests);
    }

    private CopilotPatchOp setCaseNote(JsonNode node, Set<String> known) {
      Integer caseIndex = caseIndex(node, "case");
      String key = key(node, "key");
      if (key != null && !known.contains(key)) {
        add("key", CopilotPatchViolation.UNKNOWN_DIMENSION, "Dimensión que no existe en el borrador");
      }
      JsonNode score = node.get("score");
      Integer value = null;
      if (score == null || !score.isIntegralNumber()) {
        add("score", CopilotPatchViolation.INVALID_TYPE, "Tiene que ser un entero");
      } else if (score.intValue() < SCORE_MIN || score.intValue() > SCORE_MAX) {
        add("score", CopilotPatchViolation.OUT_OF_RANGE, "Tiene que estar entre 0 y 100");
      } else {
        value = score.intValue();
      }
      return caseIndex == null || key == null || value == null || !clean() ? null
          : new CopilotPatchOp.SetCaseNote(caseIndex, key, value);
    }

    private CopilotPatchOp caseOnly(JsonNode node, String op) {
      Integer caseIndex = caseIndex(node, "case");
      if (caseIndex == null || !clean()) {
        return null;
      }
      return switch (op) {
        case "confirm_case_notes" -> new CopilotPatchOp.ConfirmCaseNotes(caseIndex);
        default -> new CopilotPatchOp.SkipRehearsal(caseIndex);
      };
    }

    private CopilotPatchOp setSkillsDecision(JsonNode node) {
      JsonNode use = node.get("use_skills");
      if (use == null || !use.isBoolean()) {
        add("use_skills", CopilotPatchViolation.INVALID_TYPE, "Tiene que ser true o false");
        return null;
      }
      return new CopilotPatchOp.SetSkillsDecision(use.booleanValue());
    }

    private Integer caseIndex(JsonNode node, String field) {
      JsonNode value = node.get(field);
      if (value == null || !value.isIntegralNumber()) {
        add(field, CopilotPatchViolation.INVALID_TYPE, "Tiene que ser un índice entero");
        return null;
      }
      if (value.intValue() < 0) {
        add(field, CopilotPatchViolation.OUT_OF_RANGE, "El índice no puede ser negativo");
        return null;
      }
      return value.intValue();
    }

    private String key(JsonNode node, String field) {
      String key = text(node, field, MAX_NAME, true);
      if (key == null) {
        return null;
      }
      if (!DIMENSION_KEY.matcher(key).matches()) {
        add(field, CopilotPatchViolation.INVALID_KEY, "La clave usa minúsculas, dígitos o _ (2 a 40)");
        return null;
      }
      return key;
    }

    private String text(JsonNode node, String field, int max, boolean required) {
      JsonNode value = node.get(field);
      if (value == null || value.isNull()) {
        if (required) {
          add(field, CopilotPatchViolation.REQUIRED, "Falta el campo");
        }
        return null;
      }
      if (!value.isTextual()) {
        add(field, CopilotPatchViolation.INVALID_TYPE, "Tiene que ser texto");
        return null;
      }
      String text = value.asText().strip();
      if (text.isEmpty()) {
        if (required) {
          add(field, CopilotPatchViolation.REQUIRED, "No puede estar vacío");
        }
        return null;
      }
      if (text.length() > max) {
        add(field, CopilotPatchViolation.TOO_LONG, "Supera el largo máximo de " + max);
        return null;
      }
      return text;
    }

    private BigDecimal weight(JsonNode node, String field) {
      JsonNode value = node.get(field);
      if (value == null || value.isNull()) {
        return null;
      }
      if (!value.isNumber()) {
        add(field, CopilotPatchViolation.INVALID_TYPE, "Tiene que ser un número");
        return null;
      }
      BigDecimal weight = value.decimalValue();
      if (weight.compareTo(BigDecimal.valueOf(SCORE_MIN)) < 0 || weight.compareTo(BigDecimal.valueOf(SCORE_MAX)) > 0) {
        add(field, CopilotPatchViolation.OUT_OF_RANGE, "El peso tiene que estar entre 0 y 100");
        return null;
      }
      return weight;
    }

    private UUID uuid(JsonNode node, String field) {
      JsonNode value = node.get(field);
      if (value == null || value.isNull()) {
        return null;
      }
      if (!value.isTextual()) {
        add(field, CopilotPatchViolation.INVALID_TYPE, "Tiene que ser un UUID o null");
        return null;
      }
      try {
        return UUID.fromString(value.asText());
      } catch (IllegalArgumentException invalid) {
        add(field, CopilotPatchViolation.INVALID_VALUE, "No es un UUID válido");
        return null;
      }
    }

    private boolean bool(JsonNode node, String field, boolean fallback) {
      JsonNode value = node.get(field);
      if (value == null || value.isNull()) {
        return fallback;
      }
      if (!value.isBoolean()) {
        add(field, CopilotPatchViolation.INVALID_TYPE, "Tiene que ser true o false");
        return fallback;
      }
      return value.booleanValue();
    }
  }
}

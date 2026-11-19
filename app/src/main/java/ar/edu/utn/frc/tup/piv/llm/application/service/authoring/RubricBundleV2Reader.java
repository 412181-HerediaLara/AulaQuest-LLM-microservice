package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleKind;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleSkill;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleValidation;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleViolation;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.GoldenSetLevelCoverage;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricBundleV2;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricBundleV2.GoldenCase;
import com.fasterxml.jackson.databind.JsonNode;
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
  /** Campos obligatorios de la raíz con cualquier {@code kind}. */
  static final Set<String> REQUIRED_ROOT = Set.of("schema_version", "kind", "golden_cases");
  /** Obligatorios solo con COURSE. */
  static final Set<String> REQUIRED_COURSE_ROOT = Set.of("dimensions");
  /** Campos de una dimensión. */
  static final Set<String> DIMENSION_FIELDS = Set.of("key", "name", "weight", "description", "levels");
  /** Campos obligatorios de una dimensión. */
  static final Set<String> REQUIRED_DIMENSION = Set.of("key", "name", "weight", "description", "levels");
  /** Campos de un caso. */
  static final Set<String> CASE_FIELDS = Set.of("level_hint", "transcript", "reference_scores",
      "score_justifications", "score_source", "challenge_context");
  /** Campos obligatorios de un caso. */
  static final Set<String> REQUIRED_CASE = Set.of("transcript", "reference_scores");
  /** Campos de un turno. */
  static final Set<String> TURN_FIELDS = Set.of("role", "content");
  /** Largo máximo de un valor de contexto. */
  static final int MAX_CONTEXT_VALUE = 2000;
  /** Largo máximo del enunciado del desafío en un caso. */
  static final int MAX_CHALLENGE_CONTEXT = 4000;
  /** Forma canónica de un UUID. */
  static final Pattern UUID_TEXT = Pattern.compile(
      "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");
  /** El desafío es obligatorio con CHALLENGE. */
  static final String CHALLENGE_ID_REQUIRED = "CHALLENGE_ID_REQUIRED";
  /** Con COURSE no va challenge_id. */
  static final String CHALLENGE_ID_NOT_ALLOWED = "CHALLENGE_ID_NOT_ALLOWED";
  /** Con la rúbrica heredada no va teacher_prompt. */
  static final String TEACHER_PROMPT_WITH_INHERITED_RUBRIC = "TEACHER_PROMPT_WITH_INHERITED_RUBRIC";
  /** Un caso no trae score_source y se toma como del docente. */
  static final String SCORE_SOURCE_MISSING = "SCORE_SOURCE_MISSING";

  private RubricBundleV2Reader() {
  }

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
    List<BundleSkill> skills = BundleSkillsReader.read(issues, bundle.get("skills"));
    BundleDimensionsReader.Dimensions dimensions = BundleDimensionsReader.read(issues, bundle.get("dimensions"),
        kind == BundleKind.CHALLENGE);
    if (dimensions.inherited() && teacherPrompt != null && !teacherPrompt.isBlank()) {
      issues.error("/teacher_prompt", TEACHER_PROMPT_WITH_INHERITED_RUBRIC,
          "Con la rúbrica heredada del curso no va teacher_prompt: es el de la rúbrica del curso. "
              + "Quitalo, o agregá 'dimensions' para una rúbrica propia del desafío");
    }
    List<GoldenCase> cases = RubricBundleV2CasesReader.read(issues, bundle.get("golden_cases"),
        dimensions.inherited() ? null : dimensions.keys());
    if (issues.errorCount() == 0 && !dimensions.inherited()) {
      checkLevelCoverage(issues, dimensions.valid(), cases);
    }
    if (kind == null || issues.errorCount() > 0) {
      return issues.result(null);
    }
    return issues.result(new RubricBundleV2(new RubricBundleV2.Scope(kind, challengeId,
        BundleSkillsReader.given(bundle.get("skills"))), context, teacherPrompt, skills, dimensions.valid(), cases));
  }

  // Cada criterio se mide con su propia escala de anclas (decisión 13).
  private static void checkLevelCoverage(BundleIssues issues, List<RubricBundleV2.Dimension> dimensions,
      List<GoldenCase> cases) {
    if (dimensions.stream().anyMatch(dimension -> dimension.anchors() == null)) {
      return;
    }
    Map<String, List<Integer>> anchors = new LinkedHashMap<>();
    for (var dimension : dimensions) {
      anchors.put(dimension.key(), List.of(dimension.anchors().low().referenceScore(),
          dimension.anchors().medium().referenceScore(), dimension.anchors().high().referenceScore()));
    }
    for (BundleViolation issue : GoldenSetLevelCoverage.issues(cases.size(),
        cases.stream().map(GoldenCase::referenceScores).toList(), anchors)) {
      issues.coverage(issue, GoldenSetLevelCoverage.isWarning(issue));
    }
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
}

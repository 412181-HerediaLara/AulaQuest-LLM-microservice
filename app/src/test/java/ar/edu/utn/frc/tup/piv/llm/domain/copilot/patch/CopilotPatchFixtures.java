package ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch;

import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.CaseStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.RehearsalState;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.ReviewStatus;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/** Borradores de prueba: un bundle v2 de curso con dos dimensiones y tres casos con notas. */
public final class CopilotPatchFixtures {

  public static final ObjectMapper MAPPER = new ObjectMapper();

  private CopilotPatchFixtures() {
  }

  /** Borrador completo y válido: claridad 40, autonomía 60, tres casos con notas de ambas dimensiones. */
  public static ObjectNode completeDraft() {
    ObjectNode root = MAPPER.createObjectNode();
    root.put("schema_version", 2);
    root.put("kind", "COURSE");
    root.putNull("challenge_id");
    ArrayNode dims = root.putArray("dimensions");
    dims.add(dimension("claridad", "Claridad", 40, "Explica el problema con sus palabras"));
    dims.add(dimension("autonomia", "Autonomía", 60, "Intenta antes de pedir ayuda"));
    ArrayNode cases = root.putArray("golden_cases");
    cases.add(goldenCase(50, 60));
    cases.add(goldenCase(20, 80));
    cases.add(goldenCase(90, 10));
    return root;
  }

  /** Borrador de curso con tres casos SIN notas: el punto de partida para armar dimensiones y notas. */
  public static ObjectNode casesWithoutNotes() {
    ObjectNode root = MAPPER.createObjectNode();
    root.put("schema_version", 2);
    root.put("kind", "COURSE");
    root.putNull("challenge_id");
    root.putArray("dimensions");
    ArrayNode cases = root.putArray("golden_cases");
    for (int i = 0; i < 3; i++) {
      ObjectNode golden = cases.addObject();
      golden.put("level_hint", "MEDIUM");
      transcript(golden);
      golden.putObject("reference_scores");
    }
    return root;
  }

  static ObjectNode dimension(String key, String name, int weight, String description) {
    ObjectNode dim = MAPPER.createObjectNode();
    dim.put("key", key);
    dim.put("name", name);
    dim.put("weight", weight);
    dim.put("description", description);
    dim.set("levels", levels(key));
    return dim;
  }

  /** Los tres niveles de una dimensión, con su nota de referencia fija (25, 60 y 90). */
  static ObjectNode levels(String key) {
    ObjectNode levels = MAPPER.createObjectNode();
    levels.set("low", level("conducta baja de " + key, "ejemplo bajo", 25));
    levels.set("medium", level("conducta media de " + key, "ejemplo medio", 60));
    levels.set("high", level("conducta alta de " + key, "ejemplo alto", 90));
    return levels;
  }

  private static ObjectNode level(String behavior, String example, int referenceScore) {
    ObjectNode level = MAPPER.createObjectNode();
    level.put("behavior", behavior);
    level.put("example", example);
    level.put("reference_score", referenceScore);
    return level;
  }

  static ObjectNode goldenCase(int claridad, int autonomia) {
    ObjectNode golden = MAPPER.createObjectNode();
    golden.put("level_hint", "MEDIUM");
    transcript(golden);
    ObjectNode scores = golden.putObject("reference_scores");
    scores.put("claridad", claridad);
    scores.put("autonomia", autonomia);
    ObjectNode source = golden.putObject("score_source");
    source.put("claridad", "TEACHER");
    source.put("autonomia", "TEACHER");
    return golden;
  }

  private static void transcript(ObjectNode golden) {
    ArrayNode turns = golden.putArray("transcript");
    turns.addObject().put("role", "STUDENT").put("content", "No entiendo el ejercicio.");
    turns.addObject().put("role", "TUTOR").put("content", "¿Qué parte te cuesta?");
  }

  /** Estado de casos de prueba: caso 0 confirmado y ensayado, casos 1 y 2 confirmados sin ensayo. */
  static CopilotDraftMeta metaWithRehearsedCase0() {
    return new CopilotDraftMeta(
        List.of(
            new CaseStatus(0, ReviewStatus.CONFIRMED, RehearsalState.DONE, Map.of("claridad", 70)),
            new CaseStatus(1, ReviewStatus.CONFIRMED, RehearsalState.NONE, null),
            new CaseStatus(2, ReviewStatus.CONFIRMED, RehearsalState.NONE, null)),
        CopilotDraftMeta.SkillsDecision.PENDING,
        true,
        false,
        List.of());
  }

  static BigDecimal weight(int value) {
    return BigDecimal.valueOf(value);
  }
}

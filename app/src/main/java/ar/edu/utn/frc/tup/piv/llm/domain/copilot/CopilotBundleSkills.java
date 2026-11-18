package ar.edu.utn.frc.tup.piv.llm.domain.copilot;

import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.SkillsDecision;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Objects;

/**
 * Cómo van las skills en el bundle v2 entregado, según la decisión del
 * docente. Función pura. INHERIT: clave {@code skills} AUSENTE (hereda las
 * versiones exactas del curso). SKIP: {@code skills: []}. USE: la lista
 * elegida. PENDING no llega a la entrega y se trata como USE. Un bundle de
 * curso nunca hereda: INHERIT equivale a ninguna.
 */
public final class CopilotBundleSkills {

  /** Clave de las skills en el bundle. */
  public static final String SKILLS = "skills";
  /** Valor de {@code kind} de un bundle de desafío. */
  private static final String CHALLENGE = "CHALLENGE";

  private CopilotBundleSkills() {
  }

  /**
   * @param bundleDraft borrador del bundle; no se modifica
   * @param decision decisión sobre las skills
   * @return copia del bundle con las skills según la decisión
   */
  public static ObjectNode forBundle(JsonNode bundleDraft, SkillsDecision decision) {
    Objects.requireNonNull(bundleDraft, "bundleDraft es obligatorio");
    Objects.requireNonNull(decision, "decision es obligatoria");
    ObjectNode root = bundleDraft.isObject()
        ? ((ObjectNode) bundleDraft).deepCopy()
        : JsonNodeFactory.instance.objectNode();
    if (decision == SkillsDecision.INHERIT && CHALLENGE.equals(root.path("kind").asText(null))) {
      root.remove(SKILLS);
    } else if (decision == SkillsDecision.INHERIT || decision == SkillsDecision.SKIP) {
      root.putArray(SKILLS);
    } else if (!root.path(SKILLS).isArray()) {
      root.set(SKILLS, new ArrayNode(JsonNodeFactory.instance));
    }
    return root;
  }
}

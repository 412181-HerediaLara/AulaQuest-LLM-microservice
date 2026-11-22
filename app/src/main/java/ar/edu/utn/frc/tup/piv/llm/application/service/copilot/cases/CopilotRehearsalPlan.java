package ar.edu.utn.frc.tup.piv.llm.application.service.copilot.cases;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.ProposedGoldenCase;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.RehearsalState;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;

/**
 * Qué casos se ensayan: la ruta {@code focus} del turno, los salteados y la
 * conversación de cada caso.
 */
final class CopilotRehearsalPlan {

  /** Prefijo de la ruta de un caso en {@code focus}. */
  private static final String FOCUS_PREFIX = "golden_cases[";

  private CopilotRehearsalPlan() {
  }

  // Ruta del caso a ensayar, o nulo para todos.
  static String focusOf(Integer index) {
    return index == null ? null : FOCUS_PREFIX + index + "]";
  }

  // Casos a ensayar: el pedido, o todos menos los que el docente salteó.
  static List<Integer> indexesOf(String focus, int count, CopilotDraftMeta meta) {
    List<Integer> out = new ArrayList<>();
    Integer only = indexOf(focus);
    for (int i = 0; i < count; i++) {
      if (only != null) {
        if (only == i) {
          out.add(i);
        }
      } else if (rehearsalOf(meta, i) != RehearsalState.SKIPPED) {
        out.add(i);
      }
    }
    return out;
  }

  static List<ProposedGoldenCase.Turn> transcriptOf(JsonNode golden) {
    List<ProposedGoldenCase.Turn> turns = new ArrayList<>();
    for (JsonNode turn : golden.path("transcript")) {
      turns.add(new ProposedGoldenCase.Turn(turn.path("role").asText(), turn.path("content").asText()));
    }
    return turns;
  }

  private static Integer indexOf(String focus) {
    if (focus == null || !focus.startsWith(FOCUS_PREFIX) || !focus.endsWith("]")) {
      return null;
    }
    try {
      return Integer.valueOf(focus.substring(FOCUS_PREFIX.length(), focus.length() - 1));
    } catch (NumberFormatException e) {
      return null;
    }
  }

  private static RehearsalState rehearsalOf(CopilotDraftMeta meta, int index) {
    return index < meta.caseStatus().size() ? meta.caseStatus().get(index).rehearsal() : RehearsalState.NONE;
  }
}

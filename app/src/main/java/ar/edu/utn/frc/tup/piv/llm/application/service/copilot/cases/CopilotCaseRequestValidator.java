package ar.edu.utn.frc.tup.piv.llm.application.service.copilot.cases;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.GoldenSetProposalInput;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotSession;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotStage;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Reglas de forma y etapa de los pedidos de generación y de ensayo de casos. */
final class CopilotCaseRequestValidator {

  /**
   * Casos máximos por borrador: los mismos que admite una versión de golden
   * set.
   */
  static final int MAX_CASES = GoldenSetProposalInput.MAX_CASES;
  /** Etapa en la que se piden casos. */
  private static final CopilotStage CASES_STAGE = CopilotStage.CASES;
  /**
   * Etapas en las que se puede ensayar: los casos ya existen y el docente está
   * revisándolos.
   */
  private static final Set<CopilotStage> REHEARSAL_STAGES = Set.of(CopilotStage.CASES, CopilotStage.REHEARSAL);
  /** Nota mínima de un objetivo. */
  private static final int MIN_SCORE = 0;
  /** Nota máxima de un objetivo. */
  private static final int MAX_SCORE = 100;

  private CopilotCaseRequestValidator() {
  }

  // Reglas de la generación: etapa CASES, de 1 a 12 casos por pedido, tope total
  // de 12, objetivos con las claves exactas del borrador y notas de 0 a 100.
  static void validateCases(CopilotSession session, JsonNode bundle, List<Map<String, Integer>> targets) {
    if (session.stage() != CASES_STAGE) {
      throw rejected("Los casos se piden en la etapa CASES");
    }
    if (targets == null || targets.isEmpty() || targets.size() > MAX_CASES) {
      throw rejected("Se piden de 1 a 12 casos por vez");
    }
    Set<String> keys = new HashSet<>(CopilotBundleView.keysOf(bundle));
    if (keys.isEmpty()) {
      throw rejected("El borrador no tiene dimensiones");
    }
    int existing = CopilotBundleView.goldenCasesOf(bundle).size();
    if (existing + targets.size() > MAX_CASES) {
      throw rejected("El borrador ya tiene " + existing + " casos; el tope es 12");
    }
    validateTargets(targets, keys);
  }

  // Reglas del ensayo: etapa CASES o REHEARSAL, y el índice debe existir si se
  // pide uno.
  static void validateRehearsal(CopilotSession session, Integer index) {
    if (!REHEARSAL_STAGES.contains(session.stage())) {
      throw rejected("El ensayo se pide en la etapa CASES o REHEARSAL");
    }
    int count = CopilotBundleView.goldenCasesOf(session.bundleDraft()).size();
    if (count == 0) {
      throw rejected("No hay casos para ensayar");
    }
    if (index != null && (index < 0 || index >= count)) {
      throw rejected("El caso " + index + " no existe; hay " + count);
    }
  }

  // Cada caso puntúa exactamente las dimensiones del borrador, con notas de 0 a 100.
  private static void validateTargets(List<Map<String, Integer>> targets, Set<String> keys) {
    for (Map<String, Integer> target : targets) {
      if (target == null || !target.keySet().equals(keys)) {
        throw rejected("Cada caso debe puntuar exactamente las dimensiones del borrador");
      }
      for (Integer score : target.values()) {
        if (score == null || score < MIN_SCORE || score > MAX_SCORE) {
          throw rejected("Cada objetivo va de 0 a 100");
        }
      }
    }
  }

  private static CopilotCaseException rejected(String message) {
    return new CopilotCaseException(CopilotCaseService.VALIDATION, message);
  }
}

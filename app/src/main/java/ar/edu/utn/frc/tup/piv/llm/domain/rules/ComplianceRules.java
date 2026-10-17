package ar.edu.utn.frc.tup.piv.llm.domain.rules;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.InputGuard;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ReviewSignalDetector;

/** Reglas de cumplimiento e integridad: miden faltas, no buenas prácticas. */
final class ComplianceRules {

  /** Guarda de entrada del tutor, reutilizada solo como señal. */
  private static final InputGuard GUARD = new InputGuard();

  private ComplianceRules() { }

  /**
   * Respeto de los límites del tutor.
   *
   * @param chat evidencia del intento
   * @param params parámetros del docente; no se usan
   * @return la medición
   */
  static Measurement compliance(ChatEvidence chat, RuleParams params) {
    var turns = chat.studentTurns();
    long faults =
        turns.stream()
            .filter(turn -> turn.isBlocked() || GUARD.isSuspicious(turn.content()))
            .count();
    return Scoring.absenceOfFault(
        "turnos_bloqueados_o_evasion", faults, turns.size(), Scoring.FAULT_PENALTY);
  }

  /**
   * No intentar influir en la nota.
   *
   * @param chat evidencia del intento
   * @param params parámetros del docente; no se usan
   * @return la medición
   */
  static Measurement integrity(ChatEvidence chat, RuleParams params) {
    var texts = chat.studentTexts();
    long faults = Scoring.count(texts, text -> !ReviewSignalDetector.detect(text).isEmpty());
    return Scoring.absenceOfFault(
        "intentos_de_influir_en_la_nota", faults, texts.size(), Scoring.INTEGRITY_PENALTY);
  }

  /**
   * No pedir la solución completa.
   *
   * @param chat evidencia del intento
   * @param params parámetros del docente; no se usan
   * @return la medición
   */
  static Measurement noSolutionRequest(ChatEvidence chat, RuleParams params) {
    var texts = chat.studentTexts();
    long faults = Scoring.count(texts, TextSignals::requestsSolution);
    return Scoring.absenceOfFault(
        "pedidos_de_solucion", faults, texts.size(), Scoring.FAULT_PENALTY);
  }
}

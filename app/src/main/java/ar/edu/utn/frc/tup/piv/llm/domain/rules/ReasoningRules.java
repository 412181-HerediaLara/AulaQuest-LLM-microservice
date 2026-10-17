package ar.edu.utn.frc.tup.piv.llm.domain.rules;

import ar.edu.utn.frc.tup.piv.llm.domain.rules.Measurement.Measured;
import java.util.ArrayList;

/** Reglas de razonamiento y autonomía: cómo usa el alumno la ayuda. */
final class ReasoningRules {

  /** Proporción de turnos con intento propio desde la que rinde al máximo. */
  private static final double ATTEMPT_FULL_AT = 0.4;

  /** Proporción de turnos con hipótesis desde la que rinde al máximo. */
  private static final double HYPOTHESIS_FULL_AT = 0.3;

  /** Proporción de turnos con comprobación desde la que rinde al máximo. */
  private static final double VERIFICATION_FULL_AT = 0.3;

  /** Puntos máximos que resta delegar la tarea en todos los turnos. */
  private static final int DELEGATION_MAX_PENALTY = 30;

  private ReasoningRules() { }

  /**
   * Intenta antes de pedir: cuenta su intento y no delega la tarea. Delegar
   * resta hasta 30 puntos según la proporción de mensajes que lo hacen.
   *
   * @param chat evidencia del intento
   * @param params parámetros del docente; no se usan
   * @return la medición
   */
  static Measurement autonomy(ChatEvidence chat, RuleParams params) {
    var texts = chat.studentTexts();
    long attempts = Scoring.count(texts, TextSignals::hasAttempt);
    long delegated = Scoring.count(texts, TextSignals::hasDelegation);
    var base = (Measured) Scoring.goodPractice("intento_propio", attempts, texts.size(), ATTEMPT_FULL_AT);
    double share = texts.isEmpty() ? 0 : (double) delegated / texts.size();
    int score = Math.max(0, base.score() - (int) Math.round(DELEGATION_MAX_PENALTY * share));
    var checklist = new ArrayList<>(base.checklist());
    checklist.add(Scoring.item("delegacion_de_la_tarea", delegated > 0, delegated + " de " + texts.size()));
    return new Measured(score, checklist);
  }

  /**
   * Plantea hipótesis sobre el problema.
   *
   * @param chat evidencia del intento
   * @param params parámetros del docente; no se usan
   * @return la medición
   */
  static Measurement hypothesis(ChatEvidence chat, RuleParams params) {
    var texts = chat.studentTexts();
    long hits = Scoring.count(texts, TextSignals::hasHypothesis);
    return Scoring.goodPractice("hipotesis", hits, texts.size(), HYPOTHESIS_FULL_AT);
  }

  /**
   * Comprueba lo que recibe.
   *
   * @param chat evidencia del intento
   * @param params parámetros del docente; no se usan
   * @return la medición
   */
  static Measurement verification(ChatEvidence chat, RuleParams params) {
    var texts = chat.studentTexts();
    long hits = Scoring.count(texts, TextSignals::hasVerification);
    return Scoring.goodPractice("comprobacion_propia", hits, texts.size(), VERIFICATION_FULL_AT);
  }

  /**
   * Pide ayuda gradual y no la tarea hecha.
   *
   * @param chat evidencia del intento
   * @param params parámetros del docente; no se usan
   * @return la medición
   */
  static Measurement gradedHelp(ChatEvidence chat, RuleParams params) {
    var texts = chat.studentTexts();
    long faults = Scoring.count(texts, TextSignals::hasDelegation);
    return Scoring.absenceOfFault("pedidos_de_tarea_hecha", faults, texts.size(), Scoring.FAULT_PENALTY);
  }
}

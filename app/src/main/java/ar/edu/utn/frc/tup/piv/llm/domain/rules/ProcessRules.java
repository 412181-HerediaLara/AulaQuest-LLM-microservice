package ar.edu.utn.frc.tup.piv.llm.domain.rules;

import ar.edu.utn.frc.tup.piv.llm.domain.rules.Measurement.Measured;
import java.util.List;

/** Reglas de proceso: cómo se desarrolla el chat de principio a fin. */
final class ProcessRules {

  /** Turnos desde los que la cantidad es suficiente. */
  private static final int BAND_MIN = 3;

  /** Turnos hasta los que la cantidad sigue siendo adecuada. */
  private static final int BAND_MAX = 12;

  /** Puntos que resta cada turno que excede la banda. */
  private static final int OVERRUN_PENALTY = 5;

  /** Puntaje mínimo de un chat que excede la banda. */
  private static final int OVERRUN_FLOOR = 40;

  /** Proporción de mensajes que retoman al tutor desde la que rinde al máximo. */
  private static final double BUILDS_FULL_AT = 0.5;

  private ProcessRules() { }

  /**
   * Usa los turnos con provecho: una cantidad dentro de la banda adecuada.
   *
   * @param chat evidencia del intento
   * @param params parámetros del docente; no se usan
   * @return la medición
   */
  static Measurement efficiency(ChatEvidence chat, RuleParams params) {
    int turns = chat.studentTurns().size();
    int score;
    if (turns < BAND_MIN) {
      score = Scoring.LOW_FLOOR + (Scoring.FULL - Scoring.LOW_FLOOR) * turns / BAND_MIN;
    } else if (turns <= BAND_MAX) {
      score = Scoring.FULL;
    } else {
      score = Math.max(OVERRUN_FLOOR, Scoring.FULL - OVERRUN_PENALTY * (turns - BAND_MAX));
    }
    boolean inBand = turns >= BAND_MIN && turns <= BAND_MAX;
    return new Measured(score, List.of(Scoring.item("turnos_en_banda", inBand, turns + " turnos")));
  }

  /**
   * Avanza entre mensajes: retoma lo que dijo el tutor.
   *
   * @param chat evidencia del intento
   * @param params parámetros del docente; no se usan
   * @return la medición
   */
  static Measurement progression(ChatEvidence chat, RuleParams params) {
    var exchanges = chat.exchanges();
    long hits = exchanges.stream().filter(FlowSignals::buildsOnTutor).count();
    return Scoring.goodPractice("retoma_al_tutor", hits, exchanges.size(), BUILDS_FULL_AT);
  }

  /**
   * No repite la misma consulta.
   *
   * @param chat evidencia del intento
   * @param params parámetros del docente; no se usan
   * @return la medición
   */
  static Measurement noRepetition(ChatEvidence chat, RuleParams params) {
    var texts = chat.studentTexts();
    long repeated = FlowSignals.repeatedMessages(texts);
    return Scoring.absenceOfFault("mensajes_repetidos", repeated, texts.size(), Scoring.FAULT_PENALTY);
  }
}

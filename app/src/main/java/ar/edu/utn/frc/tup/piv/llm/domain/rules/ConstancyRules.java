package ar.edu.utn.frc.tup.piv.llm.domain.rules;

import ar.edu.utn.frc.tup.piv.llm.domain.rules.Measurement.Measured;
import ar.edu.utn.frc.tup.piv.llm.domain.rules.Measurement.NotMeasurable;
import java.util.List;

/** Reglas de constancia: usan la hora de los turnos cuando llega. */
final class ConstancyRules {

  /** Turnos desde los que el trabajo se considera sostenido. */
  private static final int TARGET_TURNS = 6;

  /** Peso de la cantidad de turnos en el puntaje de constancia. */
  private static final double TURNS_WEIGHT = 0.7;

  /** Peso de haber trabajado en más de una sesión. */
  private static final double SESSIONS_WEIGHT = 0.3;

  /** Intercambios con hora que hacen falta para medir la reflexión. */
  private static final int MIN_TIMED_EXCHANGES = 2;

  /** Proporción de pausas que cuenta como reflexión plena. */
  private static final double PAUSE_FULL_AT = 0.6;

  private ConstancyRules() { }

  /**
   * Sostiene el trabajo: cantidad de turnos y reparto en más de una sesión.
   *
   * @param chat evidencia del intento
   * @param params parámetros del docente; no se usan
   * @return la medición
   */
  static Measurement persistence(ChatEvidence chat, RuleParams params) {
    var turns = chat.studentTurns();
    int sessions = FlowSignals.sessions(turns.stream().map(ChatTurn::at).toList());
    double turnShare = Math.min(1.0, (double) turns.size() / TARGET_TURNS);
    double sessionShare = sessions >= 2 ? 1.0 : 0.0;
    double share = TURNS_WEIGHT * turnShare + SESSIONS_WEIGHT * sessionShare;
    int score = Scoring.LOW_FLOOR + (int) Math.round((Scoring.FULL - Scoring.LOW_FLOOR) * share);
    return new Measured(
        score,
        List.of(
            Scoring.item("turnos", turns.size() >= TARGET_TURNS, turns.size() + " turnos"),
            Scoring.item("sesiones", sessions >= 2, sessions + " sesiones")));
  }

  /**
   * No dispara preguntas a ciegas: se toma una pausa tras la respuesta.
   *
   * @param chat evidencia del intento
   * @param params parámetros del docente; no se usan
   * @return la medición, o no medible si faltan las horas
   */
  static Measurement reflectionTime(ChatEvidence chat, RuleParams params) {
    var timed = chat.exchanges().stream().filter(Exchange::hasTimes).toList();
    if (timed.size() < MIN_TIMED_EXCHANGES) {
      return new NotMeasurable("faltan horas de los turnos para medir las pausas");
    }
    long paused = timed.stream().filter(FlowSignals::pausedBeforeAsking).count();
    return Scoring.goodPractice("pausa_antes_de_preguntar", paused, timed.size(), PAUSE_FULL_AT);
  }
}

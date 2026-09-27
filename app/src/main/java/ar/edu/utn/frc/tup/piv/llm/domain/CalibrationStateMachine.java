package ar.edu.utn.frc.tup.piv.llm.domain;

import java.util.EnumSet;
import java.util.Set;

/** Transiciones válidas de estado de una calibración y del resume de
 * evaluaciones que dependen de ella. */
public final class CalibrationStateMachine {
  private CalibrationStateMachine() { }

  /** @param current estado actual de la calibración
   * @param target estado destino solicitado
   * @return {@code target}, si la transición es válida
   * @throws IllegalStateException */
  public static CalibrationState transition(CalibrationState current, CalibrationState target) {
    if (!allowed(current).contains(target)) {
      throw new IllegalStateException(
          "Invalid calibration transition: " + current + " -> " + target);
    }
    return target;
  }

  /** @param state estado de la calibración
   * @return {@code true} si la calibración pasó y puede activarse */
  public static boolean canActivate(CalibrationState state) {
    return state == CalibrationState.PASSED;
  }

  /** @param state estado de la evaluación
   * @param validCalibration si existe una calibración vigente y válida
   * @return {@code true} si la evaluación debe quedar encolada por falta */
  public static boolean mustQueue(EvaluationState state, boolean validCalibration) {
    return state == EvaluationState.QUEUED && !validCalibration;
  }

  /** @param state estado actual de la evaluación
   * @param validCalibration si existe una calibración vigente y válida
   * @return {@link EvaluationState#RUNNING}
   * @throws IllegalStateException si no hay calibración válida */
  public static EvaluationState resume(EvaluationState state, boolean validCalibration) {
    if (!validCalibration || state != EvaluationState.QUEUED) {
      throw new IllegalStateException("A queued evaluation requires a valid calibration to resume");
    }
    return EvaluationState.RUNNING;
  }

  private static Set<CalibrationState> allowed(CalibrationState state) {
    return switch (state) {
      case QUEUED -> EnumSet.of(CalibrationState.RUNNING, CalibrationState.CANCELLED);
      case RUNNING ->
          EnumSet.of(CalibrationState.PASSED, CalibrationState.FAILED, CalibrationState.CANCELLED);
      case PASSED, FAILED, CANCELLED -> EnumSet.noneOf(CalibrationState.class);
    };
  }

  /** Estados por los que atraviesa una corrida de calibración. */
  public enum CalibrationState {
    /** Encolada, todavía no empezó a correr. */
    QUEUED,
    /** Corriendo actualmente. */
    RUNNING,
    /** Terminó y cumplió el umbral de calidad exigido. */
    PASSED,
    /** Terminó pero no cumplió el umbral de calidad exigido. */
    FAILED,
    /** Se canceló antes de terminar. */
    CANCELLED
  }

  /** Estados por los que atraviesa una evaluación que depende de una
   * calibración vigente. */
  public enum EvaluationState {
    /** Encolada, esperando una calibración válida para poder correr. */
    QUEUED,
    /** Corriendo actualmente. */
    RUNNING,
    /** Terminó de correr. */
    COMPLETED,
    /** Falló durante la corrida. */
    FAILED
  }
}

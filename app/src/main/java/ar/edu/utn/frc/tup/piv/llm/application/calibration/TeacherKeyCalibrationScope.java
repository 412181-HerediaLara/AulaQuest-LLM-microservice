package ar.edu.utn.frc.tup.piv.llm.application.calibration;

import java.util.UUID;
import java.util.function.Supplier;

/** La corrida de calibración que se paga con la key personal de un docente
 * (C13, fase 4c). Mientras dura, el guardarraíl de las keys personales admite
 * esa key para las llamadas de esa corrida aunque el curso todavía no tenga
 * una activación EVALUATOR: la activación nace al aprobar la calibración, y
 * exige un modelo calibrado. Fuera de la corrida no admite nada. */
public final class TeacherKeyCalibrationScope {
  /** Corrida en curso en este hilo. */
  private static final ThreadLocal<Run> ACTIVE = new ThreadLocal<>();

  private TeacherKeyCalibrationScope() { }

  /** @param <T> resultado
   * @param run corrida que se ejecuta
   * @param body trabajo de la corrida
   * @return lo que devuelve el trabajo */
  public static <T> T with(Run run, Supplier<T> body) {
    Run previous = ACTIVE.get();
    ACTIVE.set(run);
    try {
      return body.get();
    } finally {
      if (previous == null) {
        ACTIVE.remove();
      } else {
        ACTIVE.set(previous);
      }
    }
  }

  /** @param course curso de la llamada
   * @param credentialId key con la que se llama
   * @param owner dueño de la key
   * @return si la corrida en curso es de ese curso y la paga esa key de ese docente */
  public static boolean admits(UUID course, UUID credentialId, UUID owner) {
    Run run = ACTIVE.get();
    return run != null && run.course().equals(course) && run.credentialId().equals(credentialId)
        && run.owner().equals(owner);
  }

  /** @param course curso de la corrida
   * @param credentialId key personal que la paga
   * @param owner docente dueño de la key */
  public record Run(UUID course, UUID credentialId, UUID owner) { }
}

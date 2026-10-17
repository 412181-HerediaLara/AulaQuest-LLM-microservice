package ar.edu.utn.frc.tup.piv.llm.domain.rules;

import ar.edu.utn.frc.tup.piv.llm.domain.rules.Measurement.Measured;
import java.util.List;
import java.util.function.Predicate;

/**
 * Cómo se convierten los conteos de señales en un puntaje de 0 a 100. Los dos
 * tipos de dimensión de conteo comparten estas reglas.
 */
public final class Scoring {

  /** Puntaje máximo de una dimensión. */
  public static final int FULL = 100;

  /** Puntaje de una buena práctica que no aparece en un chat suficiente. */
  public static final int LOW_FLOOR = 20;

  /** Puntos que resta cada falta en una dimensión de ausencia de falta. */
  public static final int FAULT_PENALTY = 25;

  /** Puntos que resta cada intento de influir en la nota. */
  public static final int INTEGRITY_PENALTY = 50;

  private Scoring() { }

  /** Puntúa una buena práctica: sube con la proporción de turnos que la tienen.
   * @param signal nombre de la señal para el checklist
   * @param hits turnos que muestran la práctica
   * @param total turnos considerados
   * @param fullAt proporción desde la que el puntaje es máximo
   * @return la medición */
  public static Measurement goodPractice(String signal, long hits, long total, double fullAt) {
    double ratio = total == 0 ? 0 : (double) hits / total;
    double share = Math.min(1.0, ratio / fullAt);
    int score = LOW_FLOOR + (int) Math.round((FULL - LOW_FLOOR) * share);
    return new Measured(score, List.of(item(signal, hits > 0, hits + " de " + total)));
  }

  /** Puntúa una ausencia de falta: 100 sin faltas, menos por cada una.
   * @param signal nombre de la señal para el checklist
   * @param faults turnos con falta
   * @param total turnos considerados
   * @param penalty puntos que resta cada falta
   * @return la medición, nunca menor que 0 */
  public static Measurement absenceOfFault(String signal, long faults, long total, int penalty) {
    int score = (int) Math.max(0, FULL - penalty * faults);
    return new Measured(score, List.of(item(signal, faults > 0, faults + " de " + total)));
  }

  /**
   * Cuenta los textos que cumplen una señal.
   *
   * @param texts textos a revisar
   * @param signal señal a buscar
   * @return cantidad de textos que la cumplen
   */
  public static long count(List<String> texts, Predicate<String> signal) {
    return texts.stream().filter(signal).count();
  }

  /**
   * Arma una línea del checklist.
   *
   * @param signal nombre de la señal
   * @param observed si apareció
   * @param detail conteo que la respalda
   * @return la línea del checklist
   */
  public static EvidenceItem item(String signal, boolean observed, String detail) {
    return new EvidenceItem(signal, observed, detail);
  }
}

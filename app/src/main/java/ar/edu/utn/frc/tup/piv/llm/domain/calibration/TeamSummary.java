package ar.edu.utn.frc.tup.piv.llm.domain.calibration;

import java.util.List;
import java.util.Map;

/** Qué equipo certificó una corrida de calibración.
 * @param complete si estaban B y el árbitro; sin ellos se calibró con A solo
 * @param missing funciones del equipo que faltaban
 * @param doubtfulCases casos en que el equipo declaró duda
 * @param models modelo de cada miembro certificado ({@code a}, {@code b},
 *     {@code arbiter}) */
public record TeamSummary(boolean complete, List<String> missing, int doubtfulCases, Map<String, String> models) {
  /** Copias defensivas. */
  public TeamSummary {
    missing = List.copyOf(missing);
    models = Map.copyOf(models);
  }
}

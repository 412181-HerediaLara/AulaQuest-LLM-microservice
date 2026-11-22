package ar.edu.utn.frc.tup.piv.llm.domain.evaluation;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/** Lo que dijo cada miembro del equipo en cada dimensión de una nota en duda,
 * para que el docente vea el desacuerdo. Se guarda como JSON por dimensión:
 * {@code {"a": {...}, "b": {...}, "arbiter": {...}}}.
 * @param dimensions evidencia por clave de dimensión, en el orden de la rúbrica */
public record DoubtTeamEvidence(Map<String, Dimension> dimensions) {

  /** Copia defensiva; exige al menos una dimensión. */
  public DoubtTeamEvidence {
    Objects.requireNonNull(dimensions, "dimensions");
    if (dimensions.isEmpty()) {
      throw new IllegalArgumentException("The team evidence needs at least one dimension");
    }
    dimensions = Collections.unmodifiableMap(new LinkedHashMap<>(dimensions));
  }

  /** @param a veredicto del evaluador A
   * @param b veredicto del evaluador B, nulo si B no respondió
   * @param arbiter decisión del árbitro, nula si A y B coincidieron o no intervino */
  public record Dimension(Side a, Side b, Arbiter arbiter) {
    /** Exige al menos el veredicto de A. */
    public Dimension {
      Objects.requireNonNull(a, "a");
    }
  }

  /** @param level nivel elegido: low, medium o high
   * @param score puntaje de 0 a 100
   * @param quote cita del turno del alumno que justifica el nivel */
  public record Side(String level, int score, String quote) {
    /** Exige nivel y cita. */
    public Side {
      Objects.requireNonNull(level, "level");
      Objects.requireNonNull(quote, "quote");
    }
  }

  /** @param decision {@code A} o {@code B} (lado elegido) o {@code DOUBT}
   * @param rule regla citada al elegir un lado, nula con DOUBT
   * @param reason lado elegido o motivo de la duda */
  public record Arbiter(String decision, String rule, String reason) {
    /** Exige la decisión. */
    public Arbiter {
      Objects.requireNonNull(decision, "decision");
    }
  }
}

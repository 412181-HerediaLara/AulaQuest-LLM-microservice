package ar.edu.utn.frc.tup.piv.llm.domain.rules;

import java.util.List;

/**
 * Resultado de medir una dimensión: un puntaje con su evidencia, o la
 * constancia de que no se pudo medir. Nunca es un número inventado.
 */
public sealed interface Measurement {

  /**
   * Dimensión medida.
   *
   * @param score puntaje entero de 0 a 100
   * @param checklist señales observadas que respaldan el puntaje
   */
  record Measured(int score, List<EvidenceItem> checklist) implements Measurement {

    /** Copia defensiva del checklist. */
    public Measured {
      checklist = List.copyOf(checklist);
    }
  }

  /**
   * Dimensión que no se puede medir con el chat disponible.
   *
   * @param reason motivo, sin texto del alumno
   */
  record NotMeasurable(String reason) implements Measurement { }
}

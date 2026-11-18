package ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam;

import java.util.List;

/** Una dimensión donde A y B eligieron niveles distintos.
 * @param dimension clave de la dimensión
 * @param verdictA veredicto del evaluador A, con su cita
 * @param verdictB veredicto del evaluador B, con su cita
 * @param rules reglas vigentes que se pueden aplicar a esta dimensión */
public record Disagreement(String dimension, DimensionVerdict verdictA, DimensionVerdict verdictB,
    List<ArbiterRule> rules) {
  /** Copia defensiva de las reglas. */
  public Disagreement {
    rules = List.copyOf(rules);
  }

  /** @return si hay al menos una regla que el árbitro pueda citar */
  public boolean hasRules() {
    return !rules.isEmpty();
  }
}

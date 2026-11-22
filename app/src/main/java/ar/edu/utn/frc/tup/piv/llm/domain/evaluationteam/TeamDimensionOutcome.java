package ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam;

// Resultado del equipo en una dimensión de un caso: lo que leyó cada miembro y
// cómo se resolvió. level y score son nulos si quedó en duda; b es nulo sin
// equipo; arbiter es nulo si A y B coincidieron; referenceLevel es el nivel de
// la nota del docente, nulo si la rúbrica no tiene anclas comparables.
public record TeamDimensionOutcome(String dimension, TeamResolution resolution, EvaluationLevel level,
    Integer score, MemberReading a, MemberReading b, ArbiterReading arbiter, EvaluationLevel referenceLevel) {

  /** @param key clave de la dimensión con su grafía original
   * @param reference nivel de la nota de referencia del docente
   * @return el mismo resultado con su clave y su referencia */
  public TeamDimensionOutcome with(String key, EvaluationLevel reference) {
    return new TeamDimensionOutcome(key, resolution, level, score, a, b, arbiter, reference);
  }

  /** @return si el equipo no pudo decidir la dimensión */
  public boolean doubtful() {
    return resolution == TeamResolution.DOUBT;
  }
}

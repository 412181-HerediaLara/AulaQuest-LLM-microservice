package ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam;

/** Decisión del árbitro sobre una dimensión con desacuerdo de nivel: elige un
 * lado citando la regla que resuelve, o declara duda. No existe una decisión
 * que promedie ni una que elija sin regla. */
public sealed interface ArbiterDecision {

  /** El árbitro le da la razón a un lado citando una regla.
   * @param side lado elegido
   * @param ruleId regla citada, que existe entre las que recibió el árbitro
   * @param justification una frase con el porqué; vacía si no la dio */
  record Chosen(ArbiterSide side, String ruleId, String justification) implements ArbiterDecision {
    /** Sin justificación.
     * @param sideParam lado elegido
     * @param ruleIdParam regla citada */
    public Chosen(ArbiterSide sideParam, String ruleIdParam) {
      this(sideParam, ruleIdParam, "");
    }

    /** Exige lado y regla. */
    public Chosen {
      if (side == null || ruleId == null || ruleId.isBlank()) {
        throw new IllegalArgumentException("Elegir un lado exige citar una regla");
      }
      justification = DimensionVerdict.clip(justification);
    }
  }

  /** El árbitro no puede resolver: la dimensión queda en duda.
   * @param reason motivo de la duda */
  record Doubt(String reason) implements ArbiterDecision {
    /** Exige un motivo. */
    public Doubt {
      if (reason == null || reason.isBlank()) {
        throw new IllegalArgumentException("La duda necesita un motivo");
      }
    }
  }
}

package ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam;

/** Lo que decidió el árbitro en una dimensión con desacuerdo de nivel.
 * @param decision {@code CHOSEN} o {@code DOUBT}
 * @param side lado elegido, solo si eligió
 * @param rule regla citada, solo si eligió
 * @param reason motivo, solo si declaró duda */
public record ArbiterReading(String decision, ArbiterSide side, String rule, String reason) {
  /** Decisión de elegir un lado. */
  public static final String CHOSEN = "CHOSEN";
  /** Decisión de declarar duda. */
  public static final String DOUBT = "DOUBT";

  /** @param decision decisión validada del árbitro
   * @return la lectura equivalente */
  public static ArbiterReading of(ArbiterDecision decision) {
    return switch (decision) {
      case ArbiterDecision.Chosen chosen -> new ArbiterReading(CHOSEN, chosen.side(), chosen.ruleId(), null);
      case ArbiterDecision.Doubt doubt -> new ArbiterReading(DOUBT, null, null, doubt.reason());
    };
  }
}

package ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam;

import java.util.Objects;

/** Lo que decidió el árbitro en una dimensión con desacuerdo de nivel.
 * @param decision {@code CHOSEN} o {@code DOUBT}
 * @param side lado elegido, solo si eligió
 * @param rule regla citada, solo si eligió
 * @param reason motivo, solo si declaró duda
 * @param justification una frase con el porqué de la elección; vacía si no la dio */
public record ArbiterReading(String decision, ArbiterSide side, String rule, String reason, String justification) {
  /** Decisión de elegir un lado. */
  public static final String CHOSEN = "CHOSEN";
  /** Decisión de declarar duda. */
  public static final String DOUBT = "DOUBT";

  /** Normaliza la justificación ausente. */
  public ArbiterReading {
    justification = Objects.requireNonNullElse(justification, "");
  }

  /** Sin justificación.
   * @param decisionParam {@code CHOSEN} o {@code DOUBT}
   * @param sideParam lado elegido
   * @param ruleParam regla citada
   * @param reasonParam motivo de la duda */
  public ArbiterReading(String decisionParam, ArbiterSide sideParam, String ruleParam, String reasonParam) {
    this(decisionParam, sideParam, ruleParam, reasonParam, "");
  }

  /** @param decision decisión validada del árbitro
   * @return la lectura equivalente */
  public static ArbiterReading of(ArbiterDecision decision) {
    return switch (decision) {
      case ArbiterDecision.Chosen chosen -> new ArbiterReading(CHOSEN, chosen.side(), chosen.ruleId(),
          chosen.justification(), chosen.justification());
      case ArbiterDecision.Doubt doubt -> new ArbiterReading(DOUBT, null, null, doubt.reason());
    };
  }
}

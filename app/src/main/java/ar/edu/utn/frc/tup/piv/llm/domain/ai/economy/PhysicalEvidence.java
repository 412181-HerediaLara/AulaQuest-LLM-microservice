package ar.edu.utn.frc.tup.piv.llm.domain.ai.economy;

import java.math.BigDecimal;
import java.util.Objects;

/** Resultado técnico del intento, independiente de su liquidación lógica.
 * @param outcome resultado observado
 * @param usage uso real, estimado o desconocido
 * @param latencyMs tiempo observado, sin contenido del proveedor */
public record PhysicalEvidence(Outcome outcome, TokenUsage usage, long latencyMs) {
  /** Resultado técnico; UNKNOWN admite evidencia tardía posterior. */
  public enum Outcome { VALID, INVALID, FAILED, TIMEOUT, UNKNOWN }

  /** Impide evidencia negativa o incompleta. */
  public PhysicalEvidence {
    Objects.requireNonNull(outcome, "outcome");
    Objects.requireNonNull(usage, "usage");
    if (latencyMs < 0) {
      throw new IllegalArgumentException("Latencia inválida");
    }
  }


  /** Refina resultado y uso sin degradar hechos ya conocidos.
   * @param incoming observación posterior
   * @return evidencia idempotente y monotónica en calidad */
  public PhysicalEvidence refine(PhysicalEvidence incoming) {
    Objects.requireNonNull(incoming, "incoming");
    boolean previousUncertain = uncertain(outcome);
    boolean incomingUncertain = uncertain(incoming.outcome);
    if (outcome != incoming.outcome && !previousUncertain && !incomingUncertain) {
      throw new EconomicFailure(EconomicFailure.Reason.INVALID_EVIDENCE);
    }
    Outcome result = outcome;
    if (previousUncertain && (!incomingUncertain || incoming.outcome == Outcome.TIMEOUT)) {
      result = incoming.outcome;
    }
    long latency = !previousUncertain && incomingUncertain ? latencyMs : Math.max(latencyMs, incoming.latencyMs);
    return new PhysicalEvidence(result, usage.refine(incoming.usage), latency);
  }

  private static boolean uncertain(Outcome value) {
    return value == Outcome.UNKNOWN || value == Outcome.TIMEOUT;
  }

  /** Costo físico calculado con el snapshot del despacho.
   * @param price precio explícito o null si falta
   * @return costo conocido/estimado o null */
  public BigDecimal cost(PriceSnapshot price) {
    return price == null ? null : price.cost(usage);
  }
}

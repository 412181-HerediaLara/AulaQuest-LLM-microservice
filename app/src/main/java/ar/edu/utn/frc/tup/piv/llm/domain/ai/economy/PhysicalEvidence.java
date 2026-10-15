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

  /** Costo físico calculado con el snapshot del despacho.
   * @param price precio explícito o null si falta
   * @return costo conocido/estimado o null */
  public BigDecimal cost(PriceSnapshot price) {
    return price == null ? null : price.cost(usage);
  }
}

package ar.edu.utn.frc.tup.piv.llm.domain.policy;

import java.math.BigDecimal;

// Respaldo de la organización que rige junto con un cambio de modo programado.
// Mismas invariantes que el respaldo vigente: el tope existe solo con respaldo,
// es mayor que cero y lleva su período.
//  - toOrganization: si se usa la key de la organización como respaldo.
//  - capUsd y capPeriod: tope opcional, ambos o ninguno.
public record PendingFallback(boolean toOrganization, BigDecimal capUsd, FallbackCapPeriod capPeriod) {

  /** Valida el tope como lo hace la política vigente. */
  public PendingFallback {
    if (capUsd == null && capPeriod != null) {
      throw new IllegalArgumentException("El período del tope necesita un tope");
    }
    if (capUsd != null) {
      if (!toOrganization) {
        throw new IllegalArgumentException("El tope de respaldo solo existe con respaldo habilitado");
      }
      if (capUsd.signum() <= 0) {
        throw new IllegalArgumentException("El tope de respaldo debe ser mayor que cero");
      }
      if (capPeriod == null) {
        throw new IllegalArgumentException("El tope de respaldo necesita su período");
      }
    }
  }
}

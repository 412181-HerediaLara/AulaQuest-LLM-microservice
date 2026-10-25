package ar.edu.utn.frc.tup.piv.llm.domain.inference;

import java.math.BigDecimal;

/** Gasto de una operación, separado de su ejecución. Una estimación no
 * resuelve la incertidumbre: UNCERTAIN sigue así hasta reconciliar.
 * @param state NOT_CHARGED, CHARGED o UNCERTAIN
 * @param estimatedUsd costo en USD, o {@code null} si no hubo gasto
 * @param measurement PROVIDER_REPORTED o ESTIMATED, o {@code null} sin gasto */
public record InferenceCost(State state, BigDecimal estimatedUsd, Measurement measurement) {
  /** Sin gasto. */
  public static final InferenceCost NONE = new InferenceCost(State.NOT_CHARGED, null, null);

  /** Exige costo y medición si hubo gasto, y costo no negativo. */
  public InferenceCost {
    if (state == null) {
      throw new IllegalArgumentException("cost state is required");
    }
    if (state != State.NOT_CHARGED && (estimatedUsd == null || measurement == null)) {
      throw new IllegalArgumentException("a charged or uncertain cost needs its amount and measurement");
    }
    if (estimatedUsd != null && estimatedUsd.signum() < 0) {
      throw new IllegalArgumentException("cost cannot be negative");
    }
  }

  /** @param usd costo
   * @param providerReported si lo informó el proveedor
   * @return gasto confirmado */
  public static InferenceCost charged(BigDecimal usd, boolean providerReported) {
    return new InferenceCost(State.CHARGED, usd, providerReported ? Measurement.PROVIDER_REPORTED : Measurement.ESTIMATED);
  }

  /** @param estimatedUsd costo estimado
   * @return gasto incierto */
  public static InferenceCost uncertain(BigDecimal estimatedUsd) {
    return new InferenceCost(State.UNCERTAIN, estimatedUsd, Measurement.ESTIMATED);
  }

  /** Estado del gasto. */
  public enum State {
    /** No se cobró. */
    NOT_CHARGED,
    /** Se cobró. */
    CHARGED,
    /** No se sabe si se cobró. */
    UNCERTAIN
  }

  /** De dónde sale el monto. */
  public enum Measurement {
    /** Lo informó el proveedor. */
    PROVIDER_REPORTED,
    /** Se estimó con la tarifa. */
    ESTIMATED
  }
}

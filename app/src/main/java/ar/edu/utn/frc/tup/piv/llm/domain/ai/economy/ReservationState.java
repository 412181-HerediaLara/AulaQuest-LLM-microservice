package ar.edu.utn.frc.tup.piv.llm.domain.ai.economy;

/** EXPOSED retiene fondos hasta evidencia o reconciliación. */
public enum ReservationState {
  /** Retenido, sin autorización física. */
  HELD,
  /** Se autorizó al menos un intento. */
  EXPOSED,
  /** Se liquidó exactamente una tarifa lógica. */
  CONFIRMED,
  /** La retención se devolvió con evidencia suficiente. */
  RELEASED;

  /** @return si el importe sigue reduciendo el disponible */
  public boolean debitsAvailable() {
    return this != RELEASED;
  }
}

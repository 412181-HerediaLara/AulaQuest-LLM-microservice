package ar.edu.utn.frc.tup.piv.llm.application.model;

/** Movimiento del saldo de una key (V182). */
public enum FundsMovement {
  /** Corrección: fija el saldo y el consumo se cuenta desde ahí. */
  SET,
  /** Recarga: suma un monto al saldo vigente. */
  TOP_UP
}

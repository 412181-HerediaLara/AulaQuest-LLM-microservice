package ar.edu.utn.frc.tup.piv.llm.application.model;

/** Un movimiento del saldo de una key, como se guardó.
 * @param movement corrección o recarga
 * @param entry monto, motivo, autor e instante */
public record KeyFundsMovement(FundsMovement movement, ProviderFundsEntry entry) { }

package ar.edu.utn.frc.tup.piv.llm.application.model;

import java.util.UUID;

// Pedido de carga de fondos de un proveedor, tal como llega, sin validar.
/** @param providerKey proveedor de la ruta
 * @param amountUsd total aportado vigente, cadena decimal
 * @param reason motivo de la carga
 * @param idempotencyKey clave de idempotencia del pedido
 * @param actor administrador que hace la carga */
public record DeclareFunds(
    String providerKey,
    String amountUsd,
    String reason,
    UUID idempotencyKey,
    CallerIdentity actor) { }

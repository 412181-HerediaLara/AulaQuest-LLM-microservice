package ar.edu.utn.frc.tup.piv.llm.application.model;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

// Carga de fondos de un proveedor: el total aportado vigente desde entonces.
/** @param id identificador de la fila
 * @param providerKey proveedor, en minusculas
 * @param amountUsd total aportado vigente, con 4 decimales
 * @param reason motivo declarado por el administrador
 * @param createdBy administrador que hizo la carga
 * @param createdAt instante de la carga, en UTC */
public record ProviderFundsEntry(
    UUID id,
    String providerKey,
    BigDecimal amountUsd,
    String reason,
    UUID createdBy,
    Instant createdAt) { }

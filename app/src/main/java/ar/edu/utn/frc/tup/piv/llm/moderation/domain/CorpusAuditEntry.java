package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

import java.util.UUID;

/** @param version versión del corpus que produce el cambio
 * @param action CREATE, UPDATE o DELETE
 * @param before caso antes del cambio, {@code null} en un alta
 * @param after caso después del cambio, {@code null} en una baja
 * @param actor usuario ADMIN que lo hizo
 * @param reason motivo informado */
public record CorpusAuditEntry(
    int version, String action, CorpusCase before, CorpusCase after, UUID actor,
    String reason) {
}

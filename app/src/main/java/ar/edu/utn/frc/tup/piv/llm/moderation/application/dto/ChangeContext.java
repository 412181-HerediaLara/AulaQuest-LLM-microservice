package ar.edu.utn.frc.tup.piv.llm.moderation.application.dto;

import java.util.UUID;

/** Quién pide un cambio del corpus y por qué.
 * @param reason motivo informado
 * @param actor usuario ADMIN que lo pide */
public record ChangeContext(String reason, UUID actor) {
}

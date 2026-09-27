package ar.edu.utn.frc.tup.piv.llm.moderation.application.dto;

import java.util.UUID;

/**
 * Comando para resolver un incidente de moderación (LLM-S12-H02 / T2).
 *
 * @param incidentId id del incidente a resolver
 * @param resolution tipo de resolución a aplicar
 * @param resolutionReason motivo de la resolución
 * @param resolvedBy id o rol de quien resuelve el incidente
 */
public record ResolveIncidentCommand(
    UUID incidentId, String resolution, String resolutionReason, String resolvedBy) { }

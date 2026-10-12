package ar.edu.utn.frc.tup.piv.llm.moderation.application.dto;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationSeverity;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityThresholds;
import java.util.Map;

/** Pedido de guardar una versión de política (MOD-H10a): el corpus y el golden
 * pareado los pone el servidor.
 * @param thresholds umbrales por proveedor
 * @param categories severidad por categoría, por proveedor
 * @param categoryMap categoría del corpus a categoría del proveedor
 * @param change motivo y ADMIN */
public record CreatePolicyCommand(
    Map<String, SeverityThresholds> thresholds,
    Map<String, Map<String, ModerationSeverity>> categories,
    Map<String, String> categoryMap,
    ChangeContext change) {
}

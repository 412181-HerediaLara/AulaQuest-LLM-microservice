package ar.edu.utn.frc.tup.piv.llm.moderation.application.dto;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusPolicy;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationSeverity;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityThresholds;
import java.util.Map;

/** @param corpus política del corpus (MOD-H10a), unánime
 * @param thresholds umbrales por proveedor
 * @param categories severidad por categoría, por proveedor
 * @param categoryMap categoría del corpus a categoría del proveedor
 * @param goldenVersion versión del golden pareada
 * @param change motivo y ADMIN */
public record SavePolicyCommand(
    CorpusPolicy corpus,
    Map<String, SeverityThresholds> thresholds,
    Map<String, Map<String, ModerationSeverity>> categories,
    Map<String, String> categoryMap,
    int goldenVersion,
    ChangeContext change) {
}

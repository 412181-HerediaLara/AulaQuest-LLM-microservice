package ar.edu.utn.frc.tup.piv.llm.domain.generator;

/**
 * Última versión del borrador de un pedido, sin sus preguntas.
 * @param version versión del borrador
 * @param status estado de esa versión
 * @param pending preguntas pendientes
 * @param approved preguntas aprobadas
 * @param discarded preguntas descartadas
 */
public record DraftSummary(
    int version, DraftStatus status, int pending, int approved, int discarded) { }

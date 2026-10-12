package ar.edu.utn.frc.tup.piv.llm.moderation.application.dto;

/** Pedido de activar una versión de política (MOD-H10a).
 * @param version versión que pasa a regir
 * @param expectedActive versión que el ADMIN vio vigente, null si no había
 * @param change motivo y ADMIN
 * @param exceptionReason motivo de la excepción si el examen no alcanzó, o null
 * @param idempotencyKey clave del pedido, o null */
public record ActivatePolicyCommand(
    int version,
    Integer expectedActive,
    ChangeContext change,
    String exceptionReason,
    String idempotencyKey) {
}

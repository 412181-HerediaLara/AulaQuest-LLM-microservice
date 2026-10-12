package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

import java.time.Instant;

/** Una respuesta guardada de un proveedor (MOD-H10b).
 * @param result lo que dijo el proveedor
 * @param createdAt cuándo se pidió, para mostrar su antigüedad */
public record StoredProviderResponse(ClassificationResult result, Instant createdAt) {
}

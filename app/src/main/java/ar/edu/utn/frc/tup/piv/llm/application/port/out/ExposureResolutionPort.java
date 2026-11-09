package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Resolución administrativa de retenciones PROVIDER_COST que quedaron EXPOSED sin usage.
 *
 * <p>Libera la reserva como pérdida asumida por la institución, sin crear consumo para el alumno
 * ni afirmar que el proveedor no facturó. La operación original y su incertidumbre se conservan;
 * la decisión queda registrada una sola vez, con actor, motivo, evidencia y correlación. */
public interface ExposureResolutionPort {

  /** Única decisión admitida hoy: la institución asume el costo desconocido. */
  String INSTITUTIONAL_LOSS = "INSTITUTIONAL_LOSS";

  /** Resuelve una operación expuesta y la audita en la misma transacción; un replay con la misma
   * clave devuelve la resolución original sin volver a auditar.
   * @param command organización, operación, generación esperada, motivo, evidencia, clave y actor
   * @return resolución persistida
   * @throws ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure con motivo
   *     MISSING_CONFIGURATION (no existe en esa cohorte/organización), OPERATION_CLOSED (no está
   *     EXPOSED, ya resuelta o sin retención), STALE_CLAIM (generación desactualizada),
   *     ATTEMPT_IN_FLIGHT (request abierta, lease vigente o intento sin evidencia),
   *     INVALID_EVIDENCE (hay usage conocido: corresponde liquidar) o IDEMPOTENCY_CONFLICT */
  Resolution resolveExposure(Command command);

  /** @param organizationId organización afirmada por el Gateway para el administrador; debe ser la
   *     dueña de la cuenta de la operación
   * @param courseCohortId cohorte declarada por la ruta, verificada contra la operación
   * @param operationId operación PROVIDER_COST expuesta
   * @param expectedGeneration generación observada por quien decide (control optimista)
   * @param reason motivo administrativo, sin datos sensibles
   * @param evidenceReference referencia externa de la decisión (ticket, acta, constancia)
   * @param idempotencyKey identidad del comando
   * @param actorUserId administrador humano autenticado
   * @param correlationRequestId X-Request-Id de la decisión
   * @param traceparent W3C traceparent de la decisión */
  record Command(UUID organizationId, UUID courseCohortId, UUID operationId, long expectedGeneration, String reason,
      String evidenceReference, UUID idempotencyKey, UUID actorUserId, String correlationRequestId,
      String traceparent) {
    /** Exige identidad completa; los textos ya llegan normalizados por el servicio. */
    public Command {
      Objects.requireNonNull(organizationId, "organizationId");
      Objects.requireNonNull(courseCohortId, "courseCohortId");
      Objects.requireNonNull(operationId, "operationId");
      Objects.requireNonNull(reason, "reason");
      Objects.requireNonNull(evidenceReference, "evidenceReference");
      Objects.requireNonNull(idempotencyKey, "idempotencyKey");
      Objects.requireNonNull(actorUserId, "actorUserId");
      if (expectedGeneration < 1) {
        throw new IllegalArgumentException("La generación esperada debe ser positiva");
      }
    }
  }

  /** @param id identidad de la resolución
   * @param operationId operación resuelta
   * @param accountId cuenta pagadora original
   * @param decision decisión registrada
   * @param releasedUsd reserva liberada, sin crear consumo
   * @param actorUserId administrador que decidió
   * @param reason motivo registrado
   * @param evidenceReference referencia de auditoría
   * @param createdAt instante de la decisión
   * @param replay true si la clave ya había resuelto la operación */
  record Resolution(UUID id, UUID operationId, UUID accountId, String decision, BigDecimal releasedUsd,
      UUID actorUserId, String reason, String evidenceReference, Instant createdAt, boolean replay) { }
}

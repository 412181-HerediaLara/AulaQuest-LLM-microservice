package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Cierre administrativo de retenciones PROVIDER_COST EXPOSED sin usage.
 * Libera la reserva como pérdida asumida por la institución: no crea
 * consumo para el alumno ni afirma que el proveedor no facturó. La
 * decisión queda una sola vez, con actor, motivo, evidencia y traza. */
public interface ExposureResolutionPort {

  /** Única decisión admitida: la institución asume el costo desconocido. */
  String INSTITUTIONAL_LOSS = "INSTITUTIONAL_LOSS";

  /** Resuelve y audita en una transacción; el replay no reaudita.
   * Rechaza con EconomicFailure: MISSING_CONFIGURATION, OPERATION_CLOSED,
   * STALE_CLAIM, ATTEMPT_IN_FLIGHT, INVALID_EVIDENCE o IDEMPOTENCY_CONFLICT.
   * @param command operación, generación, decisión y actor
   * @return resolución persistida; la original en replay */
  Resolution resolveExposure(Command command);

  /** Operaciones PROVIDER_COST EXPOSED de la cohorte, solo de cuentas de la
   * organización indicada, las más antiguas primero. Lectura sin locks: no
   * bloquea despachos ni resoluciones.
   * @param query organización, cohorte y tamaño de página
   * @return total pendiente y la página, con lo necesario para resolver */
  Exposures pendingExposures(Query query);

  /** @param organizationId organización del ADMIN; filtra las cuentas
   * @param courseCohortId cohorte de la ruta
   * @param limit tamaño de página, ya validado por el servicio */
  record Query(UUID organizationId, UUID courseCohortId, int limit) {
    /** Exige identidad completa y una página positiva. */
    public Query {
      Objects.requireNonNull(organizationId, "organizationId");
      Objects.requireNonNull(courseCohortId, "courseCohortId");
      if (limit <= 0) {
        throw new IllegalArgumentException("El tamaño de página debe ser positivo");
      }
    }
  }

  /** @param total operaciones EXPOSED pendientes de la cohorte
   * @param items página, las más antiguas primero */
  record Exposures(long total, List<Exposure> items) {
    /** Copia defensiva. */
    public Exposures {
      items = List.copyOf(items);
    }
  }

  /** @param operationId operación a resolver
   * @param generation generación vigente: el expected_generation a enviar
   * @param origin alumno, función y correlación del despacho
   * @param retention retención vigente e intentos físicos
   * @param timeline alta de la operación y vencimiento del lease
   * @param blocker por qué todavía no se puede resolver; null si se puede */
  record Exposure(UUID operationId, long generation, Origin origin, Retention retention, Timeline timeline,
      Blocker blocker) {
    /** @return si la resolución existente la aceptaría en este instante */
    public boolean resolvable() {
      return blocker == null;
    }
  }

  /** @param studentId alumno de la cuenta, null en cuentas de curso
   * @param functionKey función del despacho
   * @param requestId X-Request-Id del pedido que la originó */
  record Origin(UUID studentId, String functionKey, String requestId) { }

  /** @param heldUsd retención vigente de sus intentos
   * @param attempts intentos físicos de la operación */
  record Retention(BigDecimal heldUsd, int attempts) { }

  /** @param createdAt alta de la operación
   * @param leaseExpiresAt vencimiento del lease */
  record Timeline(Instant createdAt, Instant leaseExpiresAt) { }

  /** Mismos motivos públicos que los 409 de la resolución. */
  enum Blocker {
    /** Request abierta, lease vigente o intento sin evidencia. */
    IN_FLIGHT,
    /** Usage reportado: corresponde liquidar, no asumir la pérdida. */
    USAGE_KNOWN,
    /** No retiene saldo. */
    NOT_EXPOSED
  }

  /** @param organizationId organización del ADMIN, dueña de la cuenta
   * @param courseCohortId cohorte de la ruta, verificada contra la operación
   * @param operationId operación PROVIDER_COST expuesta
   * @param expectedGeneration generación observada (control optimista)
   * @param decision motivo, evidencia y clave del comando
   * @param actor administrador humano y correlación de la decisión */
  record Command(UUID organizationId, UUID courseCohortId, UUID operationId, long expectedGeneration,
      Decision decision, Actor actor) {
    /** Exige identidad completa y una generación positiva. */
    public Command {
      Objects.requireNonNull(organizationId, "organizationId");
      Objects.requireNonNull(courseCohortId, "courseCohortId");
      Objects.requireNonNull(operationId, "operationId");
      Objects.requireNonNull(decision, "decision");
      Objects.requireNonNull(actor, "actor");
      if (expectedGeneration <= 0) {
        throw new IllegalArgumentException("La generación esperada debe ser positiva");
      }
    }
  }

  /** @param reason motivo administrativo, sin datos sensibles
   * @param evidenceReference referencia externa (ticket, acta, constancia)
   * @param idempotencyKey identidad del comando */
  record Decision(String reason, String evidenceReference, UUID idempotencyKey) {
    /** Los textos ya llegan normalizados por el servicio. */
    public Decision {
      Objects.requireNonNull(reason, "reason");
      Objects.requireNonNull(evidenceReference, "evidenceReference");
      Objects.requireNonNull(idempotencyKey, "idempotencyKey");
    }
  }

  /** @param userId administrador humano autenticado
   * @param requestId X-Request-Id de la decisión
   * @param traceparent W3C traceparent de la decisión */
  record Actor(UUID userId, String requestId, String traceparent) {
    /** Exige al administrador. */
    public Actor {
      Objects.requireNonNull(userId, "userId");
    }
  }

  /** @param id identidad de la resolución
   * @param operationId operación resuelta
   * @param decision decisión registrada
   * @param releasedUsd reserva liberada, sin crear consumo
   * @param authorship quién, por qué, con qué evidencia y cuándo
   * @param replay true si la clave ya había resuelto la operación */
  record Resolution(UUID id, UUID operationId, String decision, BigDecimal releasedUsd,
      Authorship authorship, boolean replay) { }

  /** @param actorUserId administrador que decidió
   * @param reason motivo registrado
   * @param evidenceReference referencia de auditoría
   * @param createdAt instante de la decisión */
  record Authorship(UUID actorUserId, String reason, String evidenceReference, Instant createdAt) { }
}

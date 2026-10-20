package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicAccount;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Crédito sobre las asignaciones existentes, auditado en la transacción canónica. */
public interface IndividualBudgetPort {
  /** Inicialización perezosa, tras validar inscripción fuera de la transacción.
   * @param opening corte prospectivo explícito, ignorado si ya existe una apertura
   * @param initialUsd importe configurado, nunca inferido
   * @param actor iniciador autenticado para correlación
   * @return estado de inicialización */
  Initialization initialize(EconomicLedgerPort.AccountOpening opening, BigDecimal initialUsd, CallerIdentity actor);

  /** Incrementa la asignación una vez.
   * @param command destino, importe y autorización comprobada
   * @return crédito original en replay */
  Credit topUp(TopUp command);

  /** Lectura sin efectos laterales.
   * @param accountId cuenta
   * @return estado de inicialización */
  Initialization initialization(UUID accountId);

  /** Consulta consistente sin inicialización.
   * @param account identidad autorizada
   * @return saldo y estado bajo el mismo lock */
  Snapshot snapshot(EconomicAccount account);

  /** Historial por cursor estable; no crea asignaciones.
   * @param course cohorte autorizada
   * @param student alumno
   * @param cursor fila anterior, o null
   * @param limit máximo de filas
   * @return página de créditos */
  List<Credit> credits(UUID course, UUID student, UUID cursor, int limit);

  /** @param accountId cuenta determinista
   * @param status UNINITIALIZED, PENDING_POOL o READY
   * @param allocationId asignación vigente al inicializar */
  record Initialization(UUID accountId, String status, UUID allocationId) { }

  /** @param balance valores canónicos
   * @param initialization estado
   * @param allocationVersion última asignación
   * @param queriedAt reloj DB */
  record Snapshot(ProviderCostLedgerPort.Balance balance, Initialization initialization,
      UUID allocationVersion, Instant queriedAt) { }

  /** @param course cohorte validada
   * @param student destinatario activo
   * @param amountUsd incremento
   * @param reason motivo obligatorio
   * @param key clave del comando
   * @param actor identidad verificada
   * @param admin autoridad ADMIN ya comprobada */
  record TopUp(UUID course, UUID student, BigDecimal amountUsd, String reason, UUID key, CallerIdentity actor, boolean admin) { }

  /** @param id versión append-only
   * @param course cohorte
   * @param student destinatario
   * @param source origen
   * @param deltaUsd incremento o cambio absoluto histórico
   * @param totalUsd total resultante
   * @param actorId actor humano si corresponde
   * @param actorService servicio para inicialización automática
   * @param reason motivo
   * @param createdAt instante DB */
  record Credit(UUID id, UUID course, UUID student, String source, BigDecimal deltaUsd, BigDecimal totalUsd,
      UUID actorId, String actorService, String reason, Instant createdAt) { }
}

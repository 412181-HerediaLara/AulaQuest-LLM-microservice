package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicAccount;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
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

  /** Incrementa todas las asignaciones dentro de una única transacción.
   * @param command lote validado
   * @return resultado durable */
  BulkTopUpResult topUpBulk(BulkTopUp command);

  // Comando de lote validado contra Courses.
  record BulkTopUp(UUID course, List<UUID> students, BigDecimal amountUsd, String reason,
      UUID key, CallerIdentity actor, boolean admin) { }

  /** @param operationId clave estable de operación
   * @param course cohorte
   * @param items asientos persistidos
   * @param pool bolsa resultante al confirmar */
  record BulkTopUpResult(UUID operationId, UUID course, List<Credit> items, CoursePoolSnapshot pool) { }

  /** Snapshot autoritativo de la capacidad distribuible de una cohorte.
   * @param course cohorte
   * @return bolsa consistente */
  CoursePoolSnapshot coursePool(UUID course);

  // Presupuesto, asignaciones y compromisos en un snapshot consistente.
  // availableUsd conserva el saldo contable; distributableUsd limita el reparto.
  // La versión cero identifica un presupuesto sin configurar.
  record CoursePoolSnapshot(BigDecimal totalUsd, BigDecimal allocatedUsd,
      BigDecimal committedOutsideAllocationsUsd, BigDecimal availableUsd, int version, Instant asOf,
      BigDecimal distributableUsd) {
    /** Compatibilidad con replays anteriores a las restricciones por fuente. */
    public CoursePoolSnapshot {
      distributableUsd = distributableUsd == null ? availableUsd : distributableUsd;
      Objects.requireNonNull(distributableUsd, "distributableUsd");
    }

    /** @param totalParam presupuesto
     * @param allocatedParam asignaciones
     * @param committedParam compromisos externos a asignaciones
     * @param availableParam capacidad contable
     * @param versionParam versión
     * @param asOfParam instante consistente */
    public CoursePoolSnapshot(BigDecimal totalParam, BigDecimal allocatedParam,
        BigDecimal committedParam, BigDecimal availableParam, int versionParam, Instant asOfParam) {
      this(totalParam, allocatedParam, committedParam, availableParam, versionParam, asOfParam, availableParam);
    }
  }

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
  CreditPage credits(UUID course, UUID student, UUID cursor, int limit);

  /** @param items credits in descending order
   * @param nextCursor exclusive position when more credits exist */
  record CreditPage(List<Credit> items, UUID nextCursor) {
    /** Keep the page immutable. */
    public CreditPage {
      items = List.copyOf(items);
    }
  }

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

  /** @param account alumno y cohorte
   * @param amountUsd incremento positivo
   * @param reason motivo
   * @param key clave estable
   * @param actor identidad autenticada
   * @param admin autoridad ADMIN comprobada */
  record TopUp(EconomicAccount account, BigDecimal amountUsd, String reason, UUID key, CallerIdentity actor, boolean admin) {
    /** Exige una cuenta individual, sin aceptar un pagador de otro tipo. */
    public TopUp {
      if (account == null || account.kind() != EconomicAccount.Kind.STUDENT) {
        throw new IllegalArgumentException("La recarga exige alumno y cohorte");
      }
    }
    /** @return cohorte */
    public UUID course() {
      return account.courseCohortId();
    }
    /** @return alumno */
    public UUID student() {
      return account.studentId();
    }
  }

  /** @param id versión append-only
   * @param account destinatario
   * @param amounts delta y total resultante
   * @param origin autor y fuente
   * @param reason motivo histórico
   * @param createdAt reloj DB */
  record Credit(UUID id, EconomicAccount account, CreditAmounts amounts, CreditOrigin origin, String reason, Instant createdAt) {
    /** @return cohorte */
    public UUID course() {
      return account.courseCohortId();
    }
    /** @return alumno */
    public UUID student() {
      return account.studentId();
    }
    /** @return origen de asignación */
    public String source() {
      return origin.source();
    }
    /** @return incremento o cambio absoluto histórico */
    public BigDecimal deltaUsd() {
      return amounts.deltaUsd();
    }
    /** @return asignación absoluta resultante */
    public BigDecimal totalUsd() {
      return amounts.totalUsd();
    }
    /** @return usuario, null para sistema */
    public UUID actorId() {
      return origin.actorId();
    }
    /** @return servicio, null para actor humano */
    public String actorService() {
      return origin.actorService();
    }
  }

  /** @param deltaUsd cambio respecto de la versión anterior
   * @param totalUsd asignación resultante */
  record CreditAmounts(BigDecimal deltaUsd, BigDecimal totalUsd) { }

  /** @param source origen administrativo o automático
   * @param actorId usuario, cuando corresponde
   * @param actorService servicio de inicialización */
  record CreditOrigin(String source, UUID actorId, String actorService) { }
}

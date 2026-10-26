package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AuditLoggingPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.VerificationIdempotencyPort;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.IdempotencyConflictException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionOperations;

/** Idempotencia, auditoria y transaccion del reparto de dinero del curso. */
@Component
public class AllocationBookkeeping {
  /** Nombre de la operacion en la tabla de idempotencia. */
  private static final String OPERATION = "consumption.student-allocation.assign";
  /** Idempotencia ya existente. */
  private final VerificationIdempotencyPort idempotency;
  /** Bitacora de auditoria ya existente. */
  private final AuditLoggingPort auditLog;
  /** Arma las respuestas guardadas y el detalle de la auditoria. */
  private final ObjectMapper mapper;
  /** Transaccion del reparto. */
  private final TransactionOperations transactions;

  /** @param idempotencyParam idempotencia de comandos
   * @param auditParam bitacora de auditoria
   * @param mapperParam serializador JSON
   * @param transactionsParam transaccion del reparto */
  public AllocationBookkeeping(
      VerificationIdempotencyPort idempotencyParam,
      AuditLoggingPort auditParam,
      ObjectMapper mapperParam,
      TransactionOperations transactionsParam) {
    this.idempotency = idempotencyParam;
    this.auditLog = auditParam;
    this.mapper = mapperParam;
    this.transactions = transactionsParam;
  }

  /** @param actor docente que asigna
   * @param key clave de idempotencia
   * @param hash huella del contenido del pedido
   * @return vacio si es la primera vez, o la respuesta ya guardada
   * @throws IdempotencyConflictException si la clave tiene otro contenido
   *     o sigue en curso */
  public Optional<JsonNode> replay(CallerIdentity actor, UUID key, String hash) {
    try {
      return idempotency.replay(OPERATION, actor, key, hash);
    } catch (CodedException exception) {
      // Cualquier otra falla codificada es un error y no un conflicto.
      if (CatalogCodes.isIdempotencyConflict(exception)) {
        throw new IdempotencyConflictException(exception.getMessage(), exception);
      }
      throw exception;
    }
  }

  /** Libera la clave reservada si el reparto no llego a completarse.
   * @param actor docente que asigna
   * @param key clave de idempotencia */
  public void release(CallerIdentity actor, UUID key) {
    idempotency.release(OPERATION, actor, key);
  }

  /** @param <T> tipo del resultado
   * @param work trabajo que corre dentro de una sola transaccion
   * @return lo que devuelve el trabajo */
  public <T> T inTransaction(Supplier<T> work) {
    return transactions.execute(status -> work.get());
  }

  /** @param action accion auditada
   * @param type tipo del recurso afectado
   * @param resourceId recurso afectado
   * @param actor quien actua
   * @param details detalle de lo hecho; nunca contenido de conversaciones */
  public void audit(
      String action, String type, UUID resourceId, CallerIdentity actor, JsonNode details) {
    auditLog.record(action, type, resourceId, actor, details.toString());
  }

  /** Cierra la clave guardando la respuesta que se devolvera al repetir.
   * @param actor docente que asigna
   * @param key clave de idempotencia
   * @param resourceId recurso creado
   * @param response respuesta a guardar */
  public void complete(CallerIdentity actor, UUID key, UUID resourceId, JsonNode response) {
    idempotency.complete(OPERATION, actor, key, resourceId, response);
  }

  /** @return un objeto JSON vacio */
  public ObjectNode newNode() {
    return mapper.createObjectNode();
  }
}

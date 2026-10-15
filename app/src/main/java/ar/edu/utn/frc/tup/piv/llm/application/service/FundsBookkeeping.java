package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.ProviderFundsEntry;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderFundsAuditPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.VerificationIdempotencyPort;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.IdempotencyConflictException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.InvalidDataAccessApiUsageException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionOperations;

/** Idempotencia y auditoria de la carga de fondos por proveedor.
 * La carga, su auditoria y el cierre de la clave van en una transaccion. */
@Component
public class FundsBookkeeping {
  /** Nombre de la operacion en la tabla de idempotencia. */
  private static final String OPERATION = "consumption.provider-funds.declare";
  /** Idempotencia ya existente. */
  private final VerificationIdempotencyPort idempotency;
  /** Bitacora de auditoria ya existente. */
  private final ProviderFundsAuditPort audit;
  /** Arma el detalle JSON de la auditoria. */
  private final ObjectMapper mapper;
  /** Transaccion de la carga. */
  private final TransactionOperations transactions;

  /** @param idempotencyParam idempotencia de comandos
   * @param auditParam bitacora de auditoria
   * @param mapperParam serializador JSON
   * @param transactionsParam transaccion de la carga */
  public FundsBookkeeping(
      VerificationIdempotencyPort idempotencyParam,
      ProviderFundsAuditPort auditParam,
      ObjectMapper mapperParam,
      TransactionOperations transactionsParam) {
    this.idempotency = idempotencyParam;
    this.audit = auditParam;
    this.mapper = mapperParam;
    this.transactions = transactionsParam;
  }

  /** @param actor administrador que carga
   * @param key clave de idempotencia
   * @param hash huella del contenido del pedido
   * @return vacio si es la primera vez, o la respuesta ya guardada
   * @throws IdempotencyConflictException si la clave tiene otro contenido
   *     o sigue en curso */
  public Optional<JsonNode> replay(CallerIdentity actor, UUID key, String hash) {
    try {
      return idempotency.replay(OPERATION, actor, key, hash);
    } catch (IllegalArgumentException | IllegalStateException exception) {
      throw new IdempotencyConflictException(exception.getMessage(), exception);
    } catch (InvalidDataAccessApiUsageException exception) {
      // Spring traduce las dos anteriores al salir del repositorio;
      // cualquier otra causa es un error y no un conflicto.
      if (exception.getCause() instanceof IllegalArgumentException
          || exception.getCause() instanceof IllegalStateException) {
        throw new IdempotencyConflictException(exception.getMessage(), exception);
      }
      throw exception;
    }
  }

  /** Libera la clave reservada si la carga no llego a completarse.
   * @param actor administrador que carga
   * @param key clave de idempotencia */
  public void release(CallerIdentity actor, UUID key) {
    idempotency.release(OPERATION, actor, key);
  }

  /** Guarda la carga, la audita y cierra la clave en una sola transaccion.
   * @param write escritura de la carga de fondos
   * @param actor administrador que carga
   * @param key clave de idempotencia
   * @param entry carga que se guarda
   * @param response respuesta que se devuelve ante una repeticion */
  public void commit(
      Runnable write,
      CallerIdentity actor,
      UUID key,
      ProviderFundsEntry entry,
      JsonNode response) {
    transactions.executeWithoutResult(
        status -> {
          write.run();
          audit.record(
              "consumption.provider-funds.declared",
              "ai-provider-funds",
              entry.id(),
              actor,
              details(entry).toString());
          idempotency.complete(OPERATION, actor, key, entry.id(), response);
        });
  }

  /** @return un objeto JSON vacio para armar la respuesta guardada */
  public ObjectNode newNode() {
    return mapper.createObjectNode();
  }

  private ObjectNode details(ProviderFundsEntry entry) {
    return mapper
        .createObjectNode()
        .put("provider_key", entry.providerKey())
        .put("amount_usd", entry.amountUsd().toPlainString())
        .put("reason", entry.reason());
  }
}

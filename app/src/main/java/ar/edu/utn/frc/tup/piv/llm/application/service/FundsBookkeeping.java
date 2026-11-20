package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.KeyFundsMovement;
import ar.edu.utn.frc.tup.piv.llm.application.model.ProviderFundsEntry;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderFundsAuditPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.VerificationIdempotencyPort;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.IdempotencyConflictException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionOperations;

/** Idempotencia y auditoria de la carga de fondos, por proveedor o por key.
 * La carga, su auditoria y el cierre de la clave van en una transaccion. */
@Component
public class FundsBookkeeping {
  /** Nombre de la operacion en la tabla de idempotencia. */
  private static final String OPERATION = "consumption.provider-funds.declare";
  /** Campo de la respuesta guardada con el saldo cargado. */
  private static final String FUNDED_USD = "funded_usd";
  /** Idempotencia ya existente. */
  private final VerificationIdempotencyPort idempotency;
  /** Bitacora de auditoria ya existente. */
  private final ProviderFundsAuditPort audit;
  /** Arma el detalle JSON de la auditoria. */
  private final ObjectMapper mapper;
  /** Transaccion de la carga. */
  private final TransactionOperations transactions;
  /** Publica el movimiento de saldo de una key para el historial de Backoffice. */
  private final ProviderAdminAuditTrail trail;

  /** @param idempotencyParam idempotencia de comandos
   * @param auditParam bitacora de auditoria
   * @param mapperParam serializador JSON
   * @param transactionsParam transaccion de la carga
   * @param trailParam publicacion del movimiento de saldo de una key */
  public FundsBookkeeping(
      VerificationIdempotencyPort idempotencyParam,
      ProviderFundsAuditPort auditParam,
      ObjectMapper mapperParam,
      TransactionOperations transactionsParam,
      ProviderAdminAuditTrail trailParam) {
    this.idempotency = idempotencyParam;
    this.audit = auditParam;
    this.mapper = mapperParam;
    this.transactions = transactionsParam;
    this.trail = trailParam;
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
    } catch (CodedException exception) {
      // Cualquier otra falla codificada es un error y no un conflicto.
      if (CatalogCodes.isIdempotencyConflict(exception)) {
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
    record(write, actor, key, entry, () -> response, "consumption.provider-funds.declared", details(entry));
  }

  // Como commit, para un movimiento del saldo de una key (corrección o
  // recarga).
  // Devuelve la respuesta armada con la escritura, para responder a una
  // repetición. El evento del movimiento se encola en la misma transacción:
  // una repetición no llega hasta acá, así que no lo duplica.
  final JsonNode commitKeyMovement(
      Runnable write, CallerIdentity actor, UUID key, KeyFundsMovement movement, UUID credentialId,
      Supplier<JsonNode> response) {
    ObjectNode details = details(movement.entry())
        .put("credential_id", credentialId.toString())
        .put("movement", movement.movement().name());
    Supplier<JsonNode> published = () -> {
      JsonNode stored = response.get();
      trail.fundsMoved(movement, credentialId, actor, fundedOf(stored));
      return stored;
    };
    return record(write, actor, key, movement.entry(), published,
        "consumption.credential-funds." + movement.movement().name().toLowerCase(Locale.ROOT), details);
  }

  // Saldo cargado tras el movimiento, tal como quedó en la respuesta guardada.
  private static BigDecimal fundedOf(JsonNode stored) {
    return stored != null && stored.hasNonNull(FUNDED_USD) ? new BigDecimal(stored.get(FUNDED_USD).asText()) : null;
  }

  private JsonNode record(Runnable write, CallerIdentity actor, UUID key, ProviderFundsEntry entry,
      Supplier<JsonNode> response, String action, ObjectNode details) {
    JsonNode[] stored = new JsonNode[1];
    transactions.executeWithoutResult(
        status -> {
          write.run();
          stored[0] = response.get();
          audit.record(action, "ai-provider-funds", entry.id(), actor, details.toString());
          idempotency.complete(OPERATION, actor, key, entry.id(), stored[0]);
        });
    return stored[0];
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

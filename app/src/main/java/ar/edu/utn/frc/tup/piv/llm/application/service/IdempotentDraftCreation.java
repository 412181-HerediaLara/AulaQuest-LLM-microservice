package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.VerificationIdempotencyPort;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Crea un borrador una sola vez por Idempotency-Key ("Versión siguiente" de golden
 * sets y rúbricas): un reintento con la misma clave devuelve el mismo borrador. */
@Service
public class IdempotentDraftCreation {
  /** Campo del cuerpo guardado con el id del borrador. */
  private static final String DRAFT_ID = "id";

  /** Respuestas ya dadas, por Idempotency-Key. */
  private final VerificationIdempotencyPort idempotency;

  /** Reserva, creación y respuesta guardada van en una sola transacción. */
  private final TransactionTemplate transactions;

  /** @param idempotencyParam respuestas por Idempotency-Key
   * @param transactionManagerParam transacciones del datasource propio */
  public IdempotentDraftCreation(
      VerificationIdempotencyPort idempotencyParam,
      PlatformTransactionManager transactionManagerParam) {
    this.idempotency = idempotencyParam;
    this.transactions = new TransactionTemplate(transactionManagerParam);
  }

  // Todo en una transacción: si crear o guardar la respuesta falla, se deshacen
  // juntos y la clave queda libre sin borrador huérfano. `replay` bloquea la
  // fila
  // de la clave, así que un pedido concurrente con la misma clave espera a que
  // el
  // primero confirme y responde por el mismo borrador; la misma clave con otro
  // pedido lanza IllegalArgumentException (422). Solo se guarda el id: el
  // reintento devuelve el estado actual del borrador, no una foto del primero.
  /** @param request clave del pedido y su huella
   * @param current borrador vigente con ese id, o vacío si se borró
   * @param create crea el borrador y arma su respuesta
   * @param idOf id del borrador de una respuesta
   * @param <T> tipo de la respuesta
   * @return el borrador del primer pedido, o uno nuevo si el suyo se borró */
  public <T> T createOnce(
      Request request,
      Function<UUID, Optional<T>> current,
      Supplier<T> create,
      Function<T, UUID> idOf) {
    return transactions.execute(status -> {
      var replayed = idempotency.replay(
          request.operation(), request.actor(), request.key(), request.requestHash());
      if (replayed.isPresent()) {
        // Si el borrador se borró, repetirlo apuntaría a un 404: se crea otro y
        // la
        // clave pasa a responder por el nuevo.
        Optional<T> draft = current.apply(draftId(replayed.get()));
        if (draft.isPresent()) {
          return draft.get();
        }
      }
      T created = create.get();
      UUID id = idOf.apply(created);
      idempotency.complete(request.operation(), request.actor(), request.key(), id,
          JsonNodeFactory.instance.objectNode().put(DRAFT_ID, id.toString()));
      return created;
    });
  }

  /** Un pedido con Idempotency-Key.
   * @param operation espacio de nombres de la clave
   * @param actor identidad del llamador
   * @param key clave del pedido
   * @param requestHash huella del pedido (ver {@link #fingerprint}) */
  public record Request(String operation, CallerIdentity actor, UUID key, String requestHash) { }

  /** @param parts partes canónicas del pedido
   * @return huella SHA-256 en hexadecimal */
  public static String fingerprint(Object... parts) {
    var canonical = new StringBuilder();
    for (Object part : parts) {
      canonical.append(part).append('|');
    }
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
          .digest(canonical.toString().getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException impossible) {
      throw new IllegalStateException("SHA-256 no disponible", impossible);
    }
  }

  // Las filas guardadas antes de este cambio tienen la respuesta completa, que
  // también lleva el id en la raíz.
  private static UUID draftId(JsonNode stored) {
    try {
      return UUID.fromString(stored.path(DRAFT_ID).asText());
    } catch (IllegalArgumentException unreadable) {
      throw new IllegalStateException("No se pudo leer la solicitud idempotente", unreadable);
    }
  }
}

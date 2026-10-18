package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.VerificationIdempotencyPort;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.function.Supplier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Crea un borrador una sola vez por Idempotency-Key ("Versión siguiente" de golden
 * sets y rúbricas): un reintento con la misma clave devuelve el mismo borrador. */
@Service
public class IdempotentDraftCreation {
  /** Respuestas ya dadas, por Idempotency-Key. */
  private final VerificationIdempotencyPort idempotency;

  /** Guarda y devuelve la respuesta repetida tal cual. */
  private final ObjectMapper mapper;

  /** Reserva, creación y respuesta guardada van en una sola transacción. */
  private final TransactionTemplate transactions;

  /** @param idempotencyParam respuestas por Idempotency-Key
   * @param mapperParam serializador JSON de las respuestas guardadas
   * @param transactionManagerParam transacciones del datasource propio */
  public IdempotentDraftCreation(
      VerificationIdempotencyPort idempotencyParam,
      ObjectMapper mapperParam,
      PlatformTransactionManager transactionManagerParam) {
    this.idempotency = idempotencyParam;
    this.mapper = mapperParam;
    this.transactions = new TransactionTemplate(transactionManagerParam);
  }

  // Todo en una transacción: si crear o guardar la respuesta falla, se deshacen
  // juntos y la clave queda libre sin borrador huérfano. Un pedido concurrente con
  // la misma clave espera a que el primero confirme y recibe su respuesta; la misma
  // clave con otro pedido lanza IllegalArgumentException (422).
  /** @param request clave del pedido y su huella
   * @param type tipo de la respuesta guardada
   * @param stillExists si el borrador de la respuesta guardada sigue vigente
   * @param create crea el borrador y arma su respuesta
   * @param <T> tipo de la respuesta
   * @return la respuesta del primer pedido, o de uno nuevo si el suyo se borró */
  public <T extends Draft> T createOnce(
      Request request,
      Class<T> type,
      Predicate<UUID> stillExists,
      Supplier<T> create) {
    return transactions.execute(status -> {
      var replayed = idempotency.replay(
          request.operation(), request.actor(), request.key(), request.requestHash());
      if (replayed.isPresent()) {
        T stored = read(replayed.get(), type);
        if (stillExists.test(stored.id())) {
          return stored;
        }
        // El borrador se borró después: repetir su respuesta apuntaría a un 404, así
        // que se crea otro y la clave pasa a responder por el nuevo.
      }
      T created = create.get();
      idempotency.complete(request.operation(), request.actor(), request.key(),
          created.id(), toTree(created));
      return created;
    });
  }

  /** Un pedido con Idempotency-Key.
   * @param operation espacio de nombres de la clave
   * @param actor identidad del llamador
   * @param key clave del pedido
   * @param requestHash huella del pedido (ver {@link #fingerprint}) */
  public record Request(String operation, CallerIdentity actor, UUID key, String requestHash) { }

  /** Respuesta de un borrador creado de forma idempotente. */
  public interface Draft {
    /** @return id del borrador creado */
    UUID id();
  }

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

  // Pasa por el texto y no por valueToTree: el árbol de Jackson normaliza los
  // BigDecimal (30.0 → 30) y el reintento no devolvería la misma respuesta.
  private JsonNode toTree(Object response) {
    try {
      return mapper.readTree(mapper.writeValueAsString(response));
    } catch (JsonProcessingException unwritable) {
      throw new IllegalStateException("No se pudo guardar la solicitud idempotente", unwritable);
    }
  }

  private <T> T read(JsonNode stored, Class<T> type) {
    try {
      return mapper.treeToValue(stored, type);
    } catch (JsonProcessingException unreadable) {
      throw new IllegalStateException("No se pudo leer la solicitud idempotente", unreadable);
    }
  }
}

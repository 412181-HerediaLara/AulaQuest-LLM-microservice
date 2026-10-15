package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.Optional;
import java.util.UUID;

/** Stores and retrieves idempotent verification responses. */
public interface VerificationIdempotencyPort {
  /** Replays a response when the key and request content match.
   * @param operation operation namespace for the key
   * @param actor identity that owns the request
   * @param key idempotency key supplied by the caller
   * @param requestHash hash of the canonical request
   * @return stored response when this request was completed */
  Optional<JsonNode> replay(String operation, CallerIdentity actor, UUID key, String requestHash);

  /** Stores the response associated with a completed request.
   * @param operation operation namespace for the key
   * @param actor identity that owns the request
   * @param key idempotency key supplied by the caller
   * @param resourceId identifier created by the operation
   * @param response response returned to the caller */
  void complete(String operation, CallerIdentity actor, UUID key, UUID resourceId, JsonNode response);

  /** Releases a key when processing cannot be completed.
   * @param operation operation namespace for the key
   * @param actor identity that owns the request
   * @param key idempotency key supplied by the caller */
  void release(String operation, CallerIdentity actor, UUID key);
}

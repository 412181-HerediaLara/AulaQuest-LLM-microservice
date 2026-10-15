package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.VerificationIdempotencyPort;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Shared serialization boundary for idempotent calibration verification commands. */
@Service
public final class CalibrationVerificationIdempotency {
  /** Durable registry used by write operations. */
  private final VerificationIdempotencyPort repository;
  /** Serializes responses stored for replay. */
  private final ObjectMapper mapper;

  /** Creates the idempotency helper.
   * @param repositoryParam durable idempotency registry
   * @param mapperParam JSON mapper */
  public CalibrationVerificationIdempotency(VerificationIdempotencyPort repositoryParam,
      ObjectMapper mapperParam) {
    this.repository = repositoryParam;
    this.mapper = mapperParam;
  }

  /** Reserves a key or returns the stored response.
   * @param operation operation identifier
   * @param actor authenticated caller
   * @param key idempotency key
   * @param requestHash stable request hash
   * @return stored response if this is a replay */
  public Optional<JsonNode> replay(String operation, CallerIdentity actor, UUID key,
      String requestHash) {
    return repository.replay(operation, actor, key, requestHash);
  }

  /** Stores the response produced by the first request.
   * @param operation operation identifier
   * @param actor authenticated caller
   * @param key idempotency key
   * @param resourceId created or updated resource
   * @param response response object to serialize */
  public void complete(String operation, CallerIdentity actor, UUID key, UUID resourceId,
      Object response) {
    repository.complete(operation, actor, key, resourceId, mapper.valueToTree(response));
  }

  /** Releases a reserved key after a failed command.
   * @param operation operation identifier
   * @param actor authenticated caller
   * @param key idempotency key */
  public void release(String operation, CallerIdentity actor, UUID key) {
    repository.release(operation, actor, key);
  }

  /** Converts a stored idempotent response to its API DTO.
   * @param response stored JSON response
   * @param target response DTO type
   * @param <T> response type
   * @return converted API response */
  public <T> T convert(JsonNode response, Class<T> target) {
    return mapper.convertValue(response, target);
  }
}

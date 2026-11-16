package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringChangeSet;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringOperation;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringOperationKind;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidAuthoringChangeSetException;
import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import java.io.IOException;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Strict schema v1 ChangeSet reader. It tolerates only the envelope around the
 * JSON object (markdown fences, prose before or after) and rejects unknown
 * fields and context that differs from the persisted request. */
@Component
public class ChangeSetJsonReader {
  /** JSON serializer. */
  private final ObjectMapper mapper;
  /** Reader that fails on unknown keys or trailing tokens. */
  private final ObjectReader reader;

  /** @param mapperParam JSON serializer */
  public ChangeSetJsonReader(ObjectMapper mapperParam) {
    this.mapper =
        mapperParam.copy().setPropertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE);
    ObjectMapper strict = new ObjectMapper(JsonFactory.builder()
        .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .build());
    strict.setPropertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE);
    strict.disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT);
    strict.disable(MapperFeature.ALLOW_COERCION_OF_SCALARS);
    strict.enable(DeserializationFeature.FAIL_ON_NUMBERS_FOR_ENUMS);
    strict.enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
    this.reader =
        strict
            .readerFor(Payload.class)
            .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
  }

  /**
   * @param raw model response text
   * @param expected persisted request the ChangeSet must reference
   * @return the validated ChangeSet
   * @throws InvalidAuthoringChangeSetException when it does not satisfy the schema
   */
  public AuthoringChangeSet read(String raw, AuthoringRequest expected) {
    if (raw == null || raw.isBlank()) {
      throw new InvalidAuthoringChangeSetException("The ChangeSet is empty");
    }
    Payload payload;
    try {
      payload = reader.readValue(extractObject(raw));
    } catch (JsonProcessingException exception) {
      throw new InvalidAuthoringChangeSetException(
          "The ChangeSet is not pure schema v1 JSON", exception);
    }
    if (payload == null) {
      throw invalid("The ChangeSet is empty");
    }
    ChangeSetJsonValidator.validate(payload, expected);
    return new AuthoringChangeSet(
        payload.schemaVersion(),
        payload.requestId(),
        payload.courseCohortId(),
        payload.challengeId(),
        payload.baseRevision(),
        payload.snapshotSha256(),
        payload.summary(),
        payload.operations().stream().map(ChangeSetJsonReader::toDomain).toList());
  }

  /**
   * Isolates the first balanced top-level JSON object, ignoring braces inside
   * string literals. The content is not relaxed: only what surrounds it is cut.
   * @param raw model response text
   * @return the first balanced object, or {@code raw} when there is none (the
   *     strict parser then rejects it)
   */
  static String extractObject(String raw) {
    int start = raw.indexOf('{');
    if (start < 0) {
      return raw;
    }
    String candidate = raw.substring(start);
    try (JsonParser parser = new JsonFactory().createParser(candidate)) {
      parser.nextToken();
      parser.skipChildren();
      return candidate.substring(0, (int) parser.currentLocation().getCharOffset());
    } catch (IOException exception) {
      return raw;
    }
  }

  /**
   * @param changeSet validated ChangeSet
   * @return its compact JSON with snake_case keys
   */
  public String write(AuthoringChangeSet changeSet) {
    Payload payload = new Payload(
        changeSet.schemaVersion(),
        changeSet.requestId(),
        changeSet.courseCohortId(),
        changeSet.challengeId(),
        changeSet.baseRevision(),
        changeSet.snapshotSha256(),
        changeSet.summary(),
        changeSet.operations().stream().map(ChangeSetJsonReader::toPayload).toList());
    try {
      return mapper.writeValueAsString(payload);
    } catch (JsonProcessingException exception) {
      throw new IllegalStateException("Could not serialize the ChangeSet", exception);
    }
  }

  private static AuthoringOperation toDomain(OperationItem item) {
    return new AuthoringOperation(
        item.operation(),
        item.path(),
        item.beforeSha256(),
        item.afterContent());
  }

  private static OperationItem toPayload(AuthoringOperation operation) {
    return new OperationItem(
        operation.operation(),
        operation.path(),
        operation.beforeSha256(),
        operation.afterContent());
  }

  private static InvalidAuthoringChangeSetException invalid(String detail) {
    return new InvalidAuthoringChangeSetException(detail);
  }

  // ChangeSet wire shape with its request context and operations.
  record Payload(
      Integer schemaVersion,
      UUID requestId,
      UUID courseCohortId,
      UUID challengeId,
      String baseRevision,
      String snapshotSha256,
      String summary,
      List<OperationItem> operations) { }

  /** Operation wire shape.
   * @param operation change kind
   * @param path relative path
   * @param beforeSha256 snapshot hash of the prior content
   * @param afterContent final content */
  record OperationItem(
      AuthoringOperationKind operation,
      String path,
      String beforeSha256,
      String afterContent) { }
}

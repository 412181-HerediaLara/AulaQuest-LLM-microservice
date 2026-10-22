package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringChangeSet;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringOperation;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringOperationKind;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringPaths;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidAuthoringChangeSetException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.SnapshotFile;
import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/** Strict schema v1 ChangeSet reader: rejects markdown, extra text, unknown
 * fields and context that differs from the persisted request. */
@Component
public class ChangeSetJsonReader {
  /** Single contract version. */
  private static final int SCHEMA_VERSION = 1;
  /** Maximum path length. */
  private static final int MAX_PATH_LENGTH = 1000;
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
      payload = reader.readValue(raw);
    } catch (JsonProcessingException exception) {
      throw new InvalidAuthoringChangeSetException(
          "The ChangeSet is not pure schema v1 JSON", exception);
    }
    if (payload == null) {
      throw invalid("The ChangeSet is empty");
    }
    validate(payload, expected);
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
      throw new IllegalStateException("No se pudo serializar el ChangeSet", exception);
    }
  }

  private static void validate(Payload payload, AuthoringRequest expected) {
    if (payload.schemaVersion() == null || payload.schemaVersion() != SCHEMA_VERSION) {
      throw invalid("schema_version must be 1");
    }
    if (!expected.id().equals(payload.requestId())
        || !expected.courseCohortId().equals(payload.courseCohortId())
        || !expected.challengeId().equals(payload.challengeId())
        || !expected.baseRevision().equals(payload.baseRevision())
        || !expected.snapshotSha256().equals(payload.snapshotSha256())) {
      throw invalid("The ChangeSet does not match the persisted request");
    }
    if (payload.summary() == null || payload.summary().isBlank()) {
      throw invalid("summary is required");
    }
    if (payload.operations() == null || payload.operations().isEmpty()) {
      throw invalid("operations cannot be empty");
    }
    Map<String, SnapshotFile> snapshot =
        expected.snapshot().stream()
            .collect(Collectors.toMap(SnapshotFile::path, Function.identity(), (a, b) -> a));
    Set<String> seen = new HashSet<>();
    for (OperationItem item : payload.operations()) {
      validateOperation(item, snapshot, seen);
    }
  }

  private static void validateOperation(
      OperationItem item, Map<String, SnapshotFile> snapshot, Set<String> seen) {
    if (item == null || item.operation() == null) {
      throw invalid("Each operation requires operation");
    }
    AuthoringOperationKind kind = item.operation();
    String path = item.path();
    if (path == null || path.length() > MAX_PATH_LENGTH || !AuthoringPaths.isSafe(path)) {
      throw invalid("invalid or out-of-repository path");
    }
    if (!seen.add(path)) {
      throw invalid("duplicate path in the ChangeSet");
    }
    SnapshotFile current = snapshot.get(path);
    switch (kind) {
      case CREATE -> {
        if (current != null) {
          throw invalid("CREATE cannot target a snapshot file");
        }
        if (item.beforeSha256() != null) {
          throw invalid("CREATE requires a null before_sha256");
        }
        if (item.afterContent() == null || item.afterContent().isEmpty()) {
          throw invalid("CREATE requires a non-empty after_content");
        }
      }
      case MODIFY -> {
        if (current == null) {
          throw invalid("MODIFY requires a snapshot file");
        }
        requireBefore(item, current);
        if (item.afterContent() == null) {
          throw invalid("MODIFY requires after_content");
        }
      }
      case DELETE -> {
        if (current == null) {
          throw invalid("DELETE requires a snapshot file");
        }
        requireBefore(item, current);
        if (item.afterContent() != null) {
          throw invalid("DELETE requires a null after_content");
        }
      }
      default -> throw invalid("unknown operation");
    }
  }

  private static void requireBefore(OperationItem item, SnapshotFile current) {
    if (item.beforeSha256() == null || !item.beforeSha256().equals(current.sha256())) {
      throw invalid("before_sha256 does not match the snapshot");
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

  /** ChangeSet wire shape.
   * @param schemaVersion contract version
   * @param requestId request UUID
   * @param courseCohortId request cohort
   * @param challengeId request challenge
   * @param baseRevision repository revision
   * @param snapshotSha256 manifest hash
   * @param summary readable summary
   * @param operations file changes */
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

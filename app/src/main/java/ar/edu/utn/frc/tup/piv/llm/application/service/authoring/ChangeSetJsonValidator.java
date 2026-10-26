package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringPaths;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidAuthoringChangeSetException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.SnapshotFile;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Validates schema v1 payloads against the persisted authoring request. */
final class ChangeSetJsonValidator {
  /** Single contract version. */
  private static final int SCHEMA_VERSION = 1;
  /** Maximum path length. */
  private static final int MAX_PATH_LENGTH = 1000;

  private ChangeSetJsonValidator() {
    // Utility validation.
  }

  /**
   * @param payload parsed payload
   * @param expected persisted request the ChangeSet must reference
   */
  static void validate(ChangeSetJsonReader.Payload payload, AuthoringRequest expected) {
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
    for (ChangeSetJsonReader.OperationItem item : payload.operations()) {
      validateOperation(item, snapshot, seen);
    }
  }

  private static void validateOperation(
      ChangeSetJsonReader.OperationItem item,
      Map<String, SnapshotFile> snapshot,
      Set<String> seen) {
    if (item == null || item.operation() == null) {
      throw invalid("Each operation requires operation");
    }
    String path = requirePath(item.path());
    if (!seen.add(path)) {
      throw invalid("duplicate path in the ChangeSet");
    }
    SnapshotFile current = snapshot.get(path);
    switch (item.operation()) {
      case CREATE -> validateCreate(item, current);
      case MODIFY -> validateModify(item, current);
      case DELETE -> validateDelete(item, current);
      default -> throw invalid("unsupported operation");
    }
  }

  private static String requirePath(String path) {
    if (path == null || path.length() > MAX_PATH_LENGTH || !AuthoringPaths.isSafe(path)) {
      throw invalid("invalid or out-of-repository path");
    }
    return path;
  }

  private static void validateCreate(ChangeSetJsonReader.OperationItem item, SnapshotFile current) {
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

  private static void validateModify(ChangeSetJsonReader.OperationItem item, SnapshotFile current) {
    if (current == null) {
      throw invalid("MODIFY requires a snapshot file");
    }
    requireBefore(item, current);
    if (item.afterContent() == null) {
      throw invalid("MODIFY requires after_content");
    }
  }

  private static void validateDelete(ChangeSetJsonReader.OperationItem item, SnapshotFile current) {
    if (current == null) {
      throw invalid("DELETE requires a snapshot file");
    }
    requireBefore(item, current);
    if (item.afterContent() != null) {
      throw invalid("DELETE requires a null after_content");
    }
  }

  private static void requireBefore(
      ChangeSetJsonReader.OperationItem item, SnapshotFile current) {
    if (item.beforeSha256() == null || !item.beforeSha256().equals(current.sha256())) {
      throw invalid("before_sha256 does not match the snapshot");
    }
  }

  private static InvalidAuthoringChangeSetException invalid(String detail) {
    return new InvalidAuthoringChangeSetException(detail);
  }
}

package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringPaths;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidAuthoringRequestException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.SnapshotFile;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Validates the authoring creation contract and manifest hash. */
final class AuthoringRequestValidator {
  /** Maximum instruction length. */
  private static final int MAX_INSTRUCTION_CHARS = 4000;
  /** Maximum idempotency key length, matching V178 and the OpenAPI contract. */
  private static final int MAX_IDEMPOTENCY_KEY_CHARS = 200;
  /** Maximum base revision length, matching V178's VARCHAR(200). */
  private static final int MAX_BASE_REVISION_CHARS = 200;
  /** Maximum number of files admitted in a snapshot. */
  private static final int MAX_SNAPSHOT_FILES = 100;
  /** Maximum sum of UTF-8 content bytes admitted in a snapshot. */
  private static final long MAX_SNAPSHOT_CONTENT_BYTES = 262_144L;

  /** Canonical hashes. */
  private final AuthoringHashes hashes;

  /** @param hashesParam canonical hashes */
  AuthoringRequestValidator(AuthoringHashes hashesParam) {
    this.hashes = hashesParam;
  }

  /**
   * @param courseCohortId cohort from the path
   * @param command creation data
   * @param idempotencyKey header key
   * @param teacher delegated teacher
   */
  void validate(
      UUID courseCohortId,
      AuthoringRequestService.Command command,
      String idempotencyKey,
      UUID teacher) {
    List<String> violations = new ArrayList<>();
    validateTarget(courseCohortId, teacher, idempotencyKey, violations);
    validateCommand(command, violations);
    validateSnapshot(command.snapshot(), violations);
    if (!violations.isEmpty()) {
      throw new InvalidAuthoringRequestException(violations);
    }
    String manifest = hashes.manifestSha256(command.snapshot());
    if (!manifest.equalsIgnoreCase(command.snapshotSha256().strip())) {
      throw new InvalidAuthoringRequestException(
          List.of("snapshot_sha256 does not match the sent manifest"));
    }
  }

  private static void validateTarget(
      UUID courseCohortId, UUID teacher, String idempotencyKey, List<String> violations) {
    if (courseCohortId == null) {
      violations.add("course_cohort_id is required");
    }
    if (teacher == null) {
      violations.add("The delegated identity is required");
    }
    if (idempotencyKey == null || idempotencyKey.isBlank()) {
      violations.add("Idempotency-Key is required");
    } else if (idempotencyKey.length() > MAX_IDEMPOTENCY_KEY_CHARS) {
      violations.add(
          "Idempotency-Key exceeds the maximum of " + MAX_IDEMPOTENCY_KEY_CHARS + " characters");
    }
  }

  private static void validateCommand(
      AuthoringRequestService.Command command, List<String> violations) {
    if (command.challengeId() == null) {
      violations.add("challenge_id is required");
    }
    if (command.baseRevision() == null || command.baseRevision().isBlank()) {
      violations.add("base_revision is required");
    } else if (command.baseRevision().strip().length() > MAX_BASE_REVISION_CHARS) {
      violations.add(
          "base_revision exceeds the maximum of " + MAX_BASE_REVISION_CHARS + " characters");
    }
    if (command.snapshotSha256() == null || command.snapshotSha256().isBlank()) {
      violations.add("snapshot_sha256 is required");
    }
    validateInstruction(command.instruction(), violations);
  }

  private static void validateInstruction(String instruction, List<String> violations) {
    if (instruction == null || instruction.isBlank()) {
      violations.add("instruction is required");
      return;
    }
    if (instruction.strip().length() > MAX_INSTRUCTION_CHARS) {
      violations.add("instruction exceeds the maximum of " + MAX_INSTRUCTION_CHARS + " characters");
    }
  }

  private void validateSnapshot(List<SnapshotFile> snapshot, List<String> violations) {
    if (snapshot == null) {
      violations.add("snapshot is required");
      return;
    }
    if (snapshot.size() > MAX_SNAPSHOT_FILES) {
      violations.add("snapshot exceeds the maximum of " + MAX_SNAPSHOT_FILES + " files");
    }
    AuthoringHashes.duplicatePaths(snapshot)
        .forEach(path -> violations.add("duplicate path in snapshot: " + path));
    long contentBytes = 0;
    for (SnapshotFile file : snapshot) {
      contentBytes += validateFile(file, violations);
    }
    if (contentBytes > MAX_SNAPSHOT_CONTENT_BYTES) {
      violations.add(
          "snapshot exceeds the maximum of " + MAX_SNAPSHOT_CONTENT_BYTES + " bytes of content");
    }
  }

  private long validateFile(SnapshotFile file, List<String> violations) {
    if (file == null) {
      violations.add("The snapshot contains a null file");
      return 0;
    }
    if (!AuthoringPaths.isSafe(file.path())) {
      violations.add("invalid or out-of-repository path: " + safePath(file.path()));
    }
    if (file.content() == null) {
      violations.add("File " + safePath(file.path()) + " has no content");
      return 0;
    }
    if (file.sha256() == null
        || !hashes.sha256(file.content()).equalsIgnoreCase(file.sha256().strip())) {
      violations.add("sha256 does not match the content of " + safePath(file.path()));
    }
    return file.content().getBytes(StandardCharsets.UTF_8).length;
  }

  // Request paths are untrusted; violations are JSON-escaped when sent.
  private static String safePath(String path) {
    return path == null || path.isBlank() ? "<empty>" : path;
  }
}

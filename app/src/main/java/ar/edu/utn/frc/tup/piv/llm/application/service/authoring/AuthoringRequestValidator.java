package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringPaths;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidAuthoringRequestException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.SnapshotFile;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Validates the authoring creation contract and its canonical manifest hash. */
final class AuthoringRequestValidator {
  /** Maximum instruction length. */
  private static final int MAX_INSTRUCTION_CHARS = 4000;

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
    }
  }

  private static void validateCommand(
      AuthoringRequestService.Command command, List<String> violations) {
    if (command.challengeId() == null) {
      violations.add("challenge_id is required");
    }
    if (command.baseRevision() == null || command.baseRevision().isBlank()) {
      violations.add("base_revision is required");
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
    AuthoringHashes.duplicatePaths(snapshot)
        .forEach(path -> violations.add("duplicate path in snapshot: " + path));
    for (SnapshotFile file : snapshot) {
      if (file == null) {
        violations.add("The snapshot contains a null file");
        continue;
      }
      if (!AuthoringPaths.isSafe(file.path())) {
        violations.add("invalid or out-of-repository path: " + safePath(file.path()));
      }
      if (file.content() == null) {
        violations.add("File " + safePath(file.path()) + " has no content");
      } else if (file.sha256() == null
          || !hashes.sha256(file.content()).equalsIgnoreCase(file.sha256().strip())) {
        violations.add("sha256 does not match the content of " + safePath(file.path()));
      }
    }
  }

  // Does not echo the raw path to avoid reflecting untrusted content.
  private static String safePath(String path) {
    return path == null || path.isBlank() ? "<empty>" : path;
  }
}

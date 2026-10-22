package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import ar.edu.utn.frc.tup.piv.llm.application.exception.AuthoringExpiredException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.AuthoringFailedException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.AuthoringNotReadyException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.IdempotencyKeyReusedException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AuthoringRequestStore;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringChangeSet;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringPaths;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidAuthoringRequestException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.SnapshotFile;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Creates and reads durable ChangeSet requests. Creation only validates and
 * enqueues; generation runs in the worker outside the HTTP request. */
@Service
public class AuthoringRequestService {
  /** Maximum instruction length. */
  private static final int MAX_INSTRUCTION_CHARS = 4000;

  /** Persistence and queue. */
  private final AuthoringRequestStore store;
  /** Canonical hashes. */
  private final AuthoringHashes hashes;
  /** Strict ChangeSet reader. */
  private final ChangeSetJsonReader reader;

  /**
   * @param storeParam persistence and queue
   * @param hashesParam canonical hashes
   * @param readerParam ChangeSet reader
   */
  public AuthoringRequestService(
      AuthoringRequestStore storeParam,
      AuthoringHashes hashesParam,
      ChangeSetJsonReader readerParam) {
    this.store = storeParam;
    this.hashes = hashesParam;
    this.reader = readerParam;
  }

  /** Creation data.
   * @param challengeId challenge
   * @param baseRevision revision seen by Practical
   * @param snapshotSha256 sent manifest hash
   * @param instruction teacher instruction
   * @param snapshot manifest files */
  public record Command(
      UUID challengeId,
      String baseRevision,
      String snapshotSha256,
      String instruction,
      List<SnapshotFile> snapshot) { }

  /** Creation result.
   * @param request new or existing request
   * @param created whether it was created now */
  public record Accepted(AuthoringRequest request, boolean created) { }

  /**
   * Accepts the request or returns the existing one when key and payload repeat.
   * @param courseCohortId cohort from the path
   * @param command creation data
   * @param idempotencyKey header key
   * @param actor delegated identity
   * @return the request and whether it was created
   */
  @Transactional
  public Accepted request(
      UUID courseCohortId, Command command, String idempotencyKey, CallerIdentity actor) {
    UUID teacher = actor.delegatedUserId();
    validate(courseCohortId, command, idempotencyKey, teacher);
    String payloadSha256 =
        hashes.payloadSha256(
            command.challengeId(),
            command.baseRevision().strip(),
            command.snapshotSha256(),
            command.instruction().strip(),
            command.snapshot());
    var existing = store.findByKey(courseCohortId, teacher, idempotencyKey);
    if (existing.isPresent()) {
      return replay(existing.get(), payloadSha256);
    }
    var saved =
        store.saveIfAbsent(
            new AuthoringRequestStore.NewRequest(
                courseCohortId,
                command.challengeId(),
                teacher,
                idempotencyKey,
                payloadSha256,
                command.baseRevision().strip(),
                command.snapshotSha256(),
                command.instruction().strip(),
                command.snapshot(),
                actor.requestId(),
                actor.traceparent()));
    return saved.created()
        ? new Accepted(saved.request(), true)
        : replay(saved, payloadSha256);
  }

  /**
   * @param courseCohortId cohort
   * @param id request
   * @param actor delegated teacher
   * @return request status
   */
  @Transactional(readOnly = true)
  public AuthoringRequest status(UUID courseCohortId, UUID id, CallerIdentity actor) {
    return owned(courseCohortId, id, actor);
  }

  /**
   * @param courseCohortId cohort
   * @param id request
   * @param actor delegated teacher
   * @return the ChangeSet only when READY
   */
  @Transactional(readOnly = true)
  public AuthoringChangeSet changeSet(UUID courseCohortId, UUID id, CallerIdentity actor) {
    AuthoringRequest request = owned(courseCohortId, id, actor);
    return switch (request.status()) {
      case READY -> readStored(request);
      case EXPIRED -> throw new AuthoringExpiredException();
      case FAILED -> throw new AuthoringFailedException(codeOf(request));
      case PENDING, GENERATING -> throw new AuthoringNotReadyException();
    };
  }

  private AuthoringChangeSet readStored(AuthoringRequest request) {
    var stored =
        store
            .findChangeSet(request.id())
            .orElseThrow(
                () ->
                    new IllegalStateException(
                        "READY request has no ChangeSet: " + request.id()));
    return reader.read(stored.contentJson(), request);
  }

  private AuthoringRequest owned(UUID courseCohortId, UUID id, CallerIdentity actor) {
    return store
        .find(courseCohortId, actor.delegatedUserId(), id)
        .orElseThrow(() -> new ResourceNotFoundException("The ChangeSet request does not exist"));
  }

  private static String codeOf(AuthoringRequest request) {
    return request.failure() == null ? "AUTHORING_FAILED" : request.failure().code();
  }

  private static Accepted replay(AuthoringRequestStore.Saved saved, String payloadSha256) {
    if (!saved.payloadSha256().equals(payloadSha256)) {
      throw new IdempotencyKeyReusedException();
    }
    return new Accepted(saved.request(), false);
  }

  // Validates the input contract and the canonical manifest hash match.
  private void validate(
      UUID courseCohortId, Command command, String idempotencyKey, UUID teacher) {
    List<String> violations = new ArrayList<>();
    if (courseCohortId == null) {
      violations.add("course_cohort_id is required");
    }
    if (teacher == null) {
      violations.add("The delegated identity is required");
    }
    if (idempotencyKey == null || idempotencyKey.isBlank()) {
      violations.add("Idempotency-Key is required");
    }
    if (command.challengeId() == null) {
      violations.add("challenge_id is required");
    }
    if (command.baseRevision() == null || command.baseRevision().isBlank()) {
      violations.add("base_revision is required");
    }
    if (command.snapshotSha256() == null || command.snapshotSha256().isBlank()) {
      violations.add("snapshot_sha256 is required");
    }
    if (command.instruction() == null || command.instruction().isBlank()) {
      violations.add("instruction is required");
    } else if (command.instruction().strip().length() > MAX_INSTRUCTION_CHARS) {
      violations.add("instruction exceeds the maximum of " + MAX_INSTRUCTION_CHARS + " characters");
    }
    if (command.snapshot() == null) {
      violations.add("snapshot is required");
    } else {
      validateSnapshot(command.snapshot(), violations);
    }
    if (!violations.isEmpty()) {
      throw new InvalidAuthoringRequestException(violations);
    }
    String manifest = hashes.manifestSha256(command.snapshot());
    if (!manifest.equalsIgnoreCase(command.snapshotSha256().strip())) {
      throw new InvalidAuthoringRequestException(
          List.of("snapshot_sha256 does not match the sent manifest"));
    }
  }

  private void validateSnapshot(List<SnapshotFile> snapshot, List<String> violations) {
    AuthoringHashes.duplicatePaths(snapshot)
        .forEach(
            path -> violations.add("duplicate path in snapshot: " + path));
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

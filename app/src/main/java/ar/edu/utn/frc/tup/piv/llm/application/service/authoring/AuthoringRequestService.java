package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import ar.edu.utn.frc.tup.piv.llm.application.exception.AuthoringExpiredException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.AuthoringFailedException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.AuthoringNotReadyException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.IdempotencyKeyReusedException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AuthoringRequestStore;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringChangeSet;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.SnapshotFile;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Creates and reads durable ChangeSet requests. Creation only validates and
 * enqueues; generation runs in the worker outside the HTTP request. */
@Service
public class AuthoringRequestService {
  /** Persistence and queue. */
  private final AuthoringRequestStore store;
  /** Canonical hashes. */
  private final AuthoringHashes hashes;
  /** Strict ChangeSet reader. */
  private final ChangeSetJsonReader reader;
  /** Creation contract validator. */
  private final AuthoringRequestValidator validator;
  /** Guarda de IA del curso; {@code null} no verifica (compatibilidad). */
  private final CourseAiGuard guard;

  /**
   * @param storeParam persistence and queue
   * @param hashesParam canonical hashes
   * @param readerParam ChangeSet reader
   */
  public AuthoringRequestService(
      AuthoringRequestStore storeParam,
      AuthoringHashes hashesParam,
      ChangeSetJsonReader readerParam) {
    this(storeParam, hashesParam, readerParam, null);
  }

  /**
   * @param storeParam persistence and queue
   * @param hashesParam canonical hashes
   * @param readerParam ChangeSet reader
   * @param guardParam guarda de IA del curso, o {@code null}
   */
  @Autowired
  public AuthoringRequestService(
      AuthoringRequestStore storeParam,
      AuthoringHashes hashesParam,
      ChangeSetJsonReader readerParam,
      CourseAiGuard guardParam) {
    this.store = storeParam;
    this.hashes = hashesParam;
    this.reader = readerParam;
    this.validator = new AuthoringRequestValidator(hashesParam);
    this.guard = guardParam;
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
    validator.validate(courseCohortId, command, idempotencyKey, teacher);
    if (guard != null) {
      // Se rechaza al admitir: sin IA no se encola ningún trabajo que después
      // tenga que descubrirlo en el worker.
      guard.requireAi(courseCohortId, AiCallDomain.AUTHORING);
    }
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
}

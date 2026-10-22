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

/** Alta y consulta de pedidos durables de ChangeSet. El alta solo valida y
 * encola: la generación la hace el worker fuera de la petición HTTP. */
@Service
public class AuthoringRequestService {
  /** Largo máximo de la instrucción. */
  private static final int MAX_INSTRUCTION_CHARS = 4000;

  /** Persistencia y cola. */
  private final AuthoringRequestStore store;
  /** Huellas canónicas. */
  private final AuthoringHashes hashes;
  /** Lector estricto del ChangeSet. */
  private final ChangeSetJsonReader reader;

  /**
   * @param storeParam persistencia y cola
   * @param hashesParam huellas canónicas
   * @param readerParam lector del ChangeSet
   */
  public AuthoringRequestService(
      AuthoringRequestStore storeParam,
      AuthoringHashes hashesParam,
      ChangeSetJsonReader readerParam) {
    this.store = storeParam;
    this.hashes = hashesParam;
    this.reader = readerParam;
  }

  /** Datos del alta.
   * @param challengeId desafío
   * @param baseRevision revisión vista por Prácticos
   * @param snapshotSha256 hash del manifiesto enviado
   * @param instruction instrucción del docente
   * @param snapshot archivos del manifiesto */
  public record Command(
      UUID challengeId,
      String baseRevision,
      String snapshotSha256,
      String instruction,
      List<SnapshotFile> snapshot) { }

  /** Resultado del alta.
   * @param request pedido nuevo o existente
   * @param created si se creó ahora */
  public record Accepted(AuthoringRequest request, boolean created) { }

  /**
   * Acepta el pedido o devuelve el existente si repite clave y payload.
   * @param courseCohortId cohorte del path
   * @param command datos del alta
   * @param idempotencyKey clave del header
   * @param actor identidad delegada
   * @return el pedido y si se creó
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
   * @param courseCohortId cohorte
   * @param id pedido
   * @param actor docente delegado
   * @return el estado del pedido
   */
  @Transactional(readOnly = true)
  public AuthoringRequest status(UUID courseCohortId, UUID id, CallerIdentity actor) {
    return owned(courseCohortId, id, actor);
  }

  /**
   * @param courseCohortId cohorte
   * @param id pedido
   * @param actor docente delegado
   * @return el ChangeSet sólo si está READY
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
                        "El pedido READY no tiene ChangeSet: " + request.id()));
    return reader.read(stored.contentJson(), request);
  }

  private AuthoringRequest owned(UUID courseCohortId, UUID id, CallerIdentity actor) {
    return store
        .find(courseCohortId, actor.delegatedUserId(), id)
        .orElseThrow(() -> new ResourceNotFoundException("El pedido de ChangeSet no existe"));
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

  // Valida el contrato de entrada y devuelve el hash canónico del manifiesto.
  private void validate(
      UUID courseCohortId, Command command, String idempotencyKey, UUID teacher) {
    List<String> violations = new ArrayList<>();
    if (courseCohortId == null) {
      violations.add("course_cohort_id es obligatorio");
    }
    if (teacher == null) {
      violations.add("La identidad delegada es obligatoria");
    }
    if (idempotencyKey == null || idempotencyKey.isBlank()) {
      violations.add("Idempotency-Key es obligatoria");
    }
    if (command.challengeId() == null) {
      violations.add("challenge_id es obligatorio");
    }
    if (command.baseRevision() == null || command.baseRevision().isBlank()) {
      violations.add("base_revision es obligatoria");
    }
    if (command.snapshotSha256() == null || command.snapshotSha256().isBlank()) {
      violations.add("snapshot_sha256 es obligatorio");
    }
    if (command.instruction() == null || command.instruction().isBlank()) {
      violations.add("instruction es obligatoria");
    } else if (command.instruction().strip().length() > MAX_INSTRUCTION_CHARS) {
      violations.add("instruction supera el máximo de " + MAX_INSTRUCTION_CHARS + " caracteres");
    }
    if (command.snapshot() == null) {
      violations.add("snapshot es obligatorio");
    } else {
      validateSnapshot(command.snapshot(), violations);
    }
    if (!violations.isEmpty()) {
      throw new InvalidAuthoringRequestException(violations);
    }
    String manifest = hashes.manifestSha256(command.snapshot());
    if (!manifest.equalsIgnoreCase(command.snapshotSha256().strip())) {
      throw new InvalidAuthoringRequestException(
          List.of("snapshot_sha256 no coincide con el manifiesto enviado"));
    }
  }

  private void validateSnapshot(List<SnapshotFile> snapshot, List<String> violations) {
    AuthoringHashes.duplicatePaths(snapshot)
        .forEach(
            path -> violations.add("path repetido en el snapshot: " + path));
    for (SnapshotFile file : snapshot) {
      if (file == null) {
        violations.add("El snapshot contiene un archivo nulo");
        continue;
      }
      if (!AuthoringPaths.isSafe(file.path())) {
        violations.add("path inválido o fuera del repositorio: " + safePath(file.path()));
      }
      if (file.content() == null) {
        violations.add("El archivo " + safePath(file.path()) + " no tiene content");
      } else if (file.sha256() == null
          || !hashes.sha256(file.content()).equalsIgnoreCase(file.sha256().strip())) {
        violations.add("sha256 no coincide con el contenido de " + safePath(file.path()));
      }
    }
  }

  // No repite el path crudo recibido para no reflejar contenido no confiable.
  private static String safePath(String path) {
    return path == null || path.isBlank() ? "<vacío>" : path;
  }
}

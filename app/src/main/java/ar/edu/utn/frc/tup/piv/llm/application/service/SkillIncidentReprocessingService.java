package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.SkillIncidentReprocessingException;
import ar.edu.utn.frc.tup.piv.llm.application.port.in.ReprocessSkillIncidentUseCase;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillIncidentReprocessingPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillIncidentReprocessingPort.AttemptSnapshot;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillIncidentReprocessingPort.IncidentSnapshot;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillIncidentReprocessingPort.PendingReprocessingRun;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillIncidentReprocessingPort.ReenqueueRequest;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillIncidentReprocessingPort.ReprocessingRun;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillIncidentReprocessingPort.SkillVersionSnapshot;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.ReprocessingStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillState;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillStateMachine;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Orquesta el reproceso seguro de una evaluación afectada por un incidente de
 * skill ya resuelto (D-132, F5-03). Crea una subcorrida durable nueva —
 * conservando el snapshot inmutable de la evaluación previa — y reencola el
 * intento con una época nueva, sin mutar el resultado histórico ni invocar una
 * versión de skill que no esté {@code AVAILABLE}. Un replay con la misma clave
 * de idempotencia es un no-op. */
@Service
public class SkillIncidentReprocessingService implements ReprocessSkillIncidentUseCase {

  /** El incidente referenciado no existe. */
  public static final String INCIDENT_NOT_FOUND = "INCIDENT_NOT_FOUND";
  /** El incidente existe pero todavía no está resuelto. */
  public static final String INCIDENT_NOT_REPROCESSABLE = "INCIDENT_NOT_REPROCESSABLE";
  /** La versión de skill referenciada no existe. */
  public static final String SKILL_VERSION_NOT_FOUND = "SKILL_VERSION_NOT_FOUND";
  /** La versión de skill objetivo no está disponible para invocarse. */
  public static final String SKILL_VERSION_NOT_INVOCABLE = "SKILL_VERSION_NOT_INVOCABLE";
  /** El intento afectado no existe. */
  public static final String ATTEMPT_NOT_FOUND = "ATTEMPT_NOT_FOUND";
  /** El comando de reproceso está incompleto o mal formado. */
  public static final String REPROCESS_REQUEST_INVALID = "REPROCESS_REQUEST_INVALID";
  /** Another unfinished run already exists for the incident. */
  public static final String REPROCESSING_ALREADY_OPEN = "REPROCESSING_ALREADY_OPEN";
  /** La subcorrida no se pudo registrar o despachar. */
  public static final String REPROCESSING_FAILED = "REPROCESSING_FAILED";
  /** Estado de incidente que habilita el reproceso. */
  private static final String RESOLVED = "RESOLVED";
  /** Estado terminal cuya transcripción se descarta por privacidad. */
  private static final String RETRY_EXHAUSTED = "RETRY_EXHAUSTED";

  /** Puerto de persistencia del reproceso. */
  private final SkillIncidentReprocessingPort reprocessing;
  /** Mapper para el snapshot seguro mínimo cuando no hay perfil enlazado. */
  private final ObjectMapper mapper;

  /** @param reprocessingParam puerto de persistencia del reproceso
   * @param mapperParam mapper Jackson del servicio */
  public SkillIncidentReprocessingService(
      SkillIncidentReprocessingPort reprocessingParam, ObjectMapper mapperParam) {
    this.reprocessing = reprocessingParam;
    this.mapper = mapperParam;
  }

  /** {@inheritDoc}
   * @param command datos del reproceso
   * @return la subcorrida creada o la ya existente para esa clave */
  @Override
  @Transactional(noRollbackFor = SkillIncidentReprocessingException.class)
  public ReprocessingResult reprocess(ReprocessSkillIncidentCommand command) {
    validate(command);
    String idempotencyKey = normalizeKey(command);

    Optional<ReprocessingRun> existing = reprocessing.findByIdempotencyKey(idempotencyKey);
    if (existing.isPresent()) {
      ReprocessingRun prior = existing.get();
      if (!ReprocessingStatus.FAILED.name().equals(prior.status())) {
        return result(prior, idempotencyKey, false);
      }
      Optional<ReprocessingRun> retried = reprocessing.retryFailed(idempotencyKey);
      if (retried.isPresent()) {
        return dispatch(retried.get(), idempotencyKey, command);
      }
      ReprocessingRun raced = reprocessing.findByIdempotencyKey(idempotencyKey)
          .orElseThrow(() -> new SkillIncidentReprocessingException(
              REPROCESSING_FAILED, "No se pudo releer la subcorrida fallida"));
      return result(raced, idempotencyKey, false);
    }

    reprocessing.lockIncident(command.incidentId());
    if (reprocessing.hasOpenRun(command.incidentId())) {
      throw new SkillIncidentReprocessingException(
          REPROCESSING_ALREADY_OPEN, "El incidente ya tiene un reproceso en curso");
    }

    requireResolvedIncident(command.incidentId());
    SkillVersionSnapshot origin =
        requireSkillVersion(command.originSkillVersionId(), "La versión de skill no existe");
    UUID targetSkillVersionId =
        command.targetSkillVersionId() != null
            ? command.targetSkillVersionId()
            : command.originSkillVersionId();
    SkillVersionSnapshot target =
        targetSkillVersionId.equals(command.originSkillVersionId())
            ? origin
            : requireSkillVersion(
                targetSkillVersionId, "La versión de skill objetivo no existe");
    requireInvocableSkillVersion(target);
    AttemptSnapshot attempt = requireAttempt(command.targetAttemptId());

    PendingReprocessingRun pending =
        new PendingReprocessingRun(
            command.incidentId(),
            command.originSkillVersionId(),
            targetSkillVersionId,
            command.targetAttemptId(),
            attempt.courseCohortId(),
            idempotencyKey,
            attempt.profileSnapshotId(),
            safeSnapshot(command.targetAttemptId(), attempt),
            command.requestId(),
            command.traceparent());

    Optional<ReprocessingRun> inserted = reprocessing.insertPending(pending);
    if (inserted.isEmpty()) {
      ReprocessingRun raced =
          reprocessing
              .findByIdempotencyKey(idempotencyKey)
              .orElseThrow(
                  () ->
                      new SkillIncidentReprocessingException(
                          REPROCESSING_FAILED, "No se pudo registrar ni releer la subcorrida"));
      return result(raced, idempotencyKey, false);
    }
    return dispatch(inserted.get(), idempotencyKey, command);
  }

  private void validate(ReprocessSkillIncidentCommand command) {
    if (command == null
        || command.incidentId() == null
        || command.originSkillVersionId() == null
        || command.targetAttemptId() == null) {
      throw new SkillIncidentReprocessingException(
          REPROCESS_REQUEST_INVALID, "El comando de reproceso está incompleto");
    }
  }

  private String normalizeKey(ReprocessSkillIncidentCommand command) {
    String provided = command.idempotencyKey();
    return provided != null && !provided.isBlank() ? provided : deterministicKey(command);
  }

  /** Clave determinista de D4 por la terna lógica (incidente, versión de skill
   * de origen, intento destino). Dos replays del mismo reproceso convergen a la
   * misma clave sin coordinar.
   * @param command comando del reproceso
   * @return clave de idempotencia determinista */
  static String deterministicKey(ReprocessSkillIncidentCommand command) {
    String raw =
        command.incidentId()
            + "|"
            + command.originSkillVersionId()
            + "|"
            + command.targetAttemptId();
    return UUID.nameUUIDFromBytes(raw.getBytes(StandardCharsets.UTF_8)).toString();
  }

  private void requireResolvedIncident(UUID incidentId) {
    IncidentSnapshot incident =
        reprocessing
            .findIncident(incidentId)
            .orElseThrow(
                () ->
                    new SkillIncidentReprocessingException(
                        INCIDENT_NOT_FOUND, "El incidente no existe"));
    if (!RESOLVED.equals(incident.status())) {
      throw new SkillIncidentReprocessingException(
          INCIDENT_NOT_REPROCESSABLE, "El incidente todavía no está resuelto");
    }
  }

  private SkillVersionSnapshot requireSkillVersion(UUID skillVersionId, String missingMessage) {
    return reprocessing
        .findSkillVersion(skillVersionId)
        .orElseThrow(
            () ->
                new SkillIncidentReprocessingException(
                    SKILL_VERSION_NOT_FOUND, missingMessage));
  }

  private void requireInvocableSkillVersion(SkillVersionSnapshot snapshot) {
    if (!SkillStateMachine.canUse(SkillState.valueOf(snapshot.state()))) {
      throw new SkillIncidentReprocessingException(
          SKILL_VERSION_NOT_INVOCABLE,
          "La versión de skill objetivo no está disponible para invocarse");
    }
  }

  private AttemptSnapshot requireAttempt(UUID attemptId) {
    return reprocessing
        .findAttempt(attemptId)
        .orElseThrow(
            () ->
                new SkillIncidentReprocessingException(
                    ATTEMPT_NOT_FOUND, "El intento afectado no existe"));
  }

  /** Snapshot seguro de la evaluación previa: reutiliza el perfil inmutable ya
   * enlazado y, si no lo hay, guarda sólo el hash de la transcripción, nunca su
   * contenido.
   * @param attemptId intento afectado
   * @param attempt obligación leída de la base
   * @return JSON del snapshot seguro */
  private String safeSnapshot(UUID attemptId, AttemptSnapshot attempt) {
    String profileContent = attempt.profileContent();
    if (profileContent != null && !profileContent.isBlank()) {
      return profileContent;
    }
    ObjectNode node = mapper.createObjectNode();
    node.put("attemptId", attemptId.toString());
    node.put("courseCohortId", attempt.courseCohortId().toString());
    node.put("transcriptHash", attempt.transcriptHash());
    return node.toString();
  }

  private ReprocessingResult dispatch(
      ReprocessingRun run, String idempotencyKey, ReprocessSkillIncidentCommand command) {
    AttemptSnapshot attempt = requireAttempt(command.targetAttemptId());
    reprocessing.markRunning(run.reprocessingRunId());
    try {
      if (RETRY_EXHAUSTED.equals(attempt.state())) {
        // Privacy clears exhausted transcripts; only the origin can resend
        // them.
        reprocessing.markAwaitingOriginResend(run.reprocessingRunId());
        return new ReprocessingResult(
            run.reprocessingRunId(),
            idempotencyKey,
            ReprocessingStatus.AWAITING_ORIGIN_RESEND,
            true);
      }
      boolean reenqueued =
          reprocessing.reenqueueAttempt(
              new ReenqueueRequest(
                  command.targetAttemptId(),
                  command.incidentId(),
                  command.reason(),
                  idempotencyKey,
                  command.requestId(),
                  command.traceparent()));
      if (!reenqueued) {
        throw new IllegalStateException(
            "El intento " + command.targetAttemptId() + " no se pudo reencolar");
      }
      reprocessing.markCompleted(run.reprocessingRunId());
      return new ReprocessingResult(
          run.reprocessingRunId(), idempotencyKey, ReprocessingStatus.COMPLETED, true);
    } catch (RuntimeException failure) {
      reprocessing.markFailed(run.reprocessingRunId(), REPROCESSING_FAILED);
      throw new SkillIncidentReprocessingException(
          REPROCESSING_FAILED, "No se pudo despachar la subcorrida de reproceso", failure);
    }
  }

  private ReprocessingResult result(ReprocessingRun run, String idempotencyKey, boolean created) {
    return new ReprocessingResult(
        run.reprocessingRunId(),
        idempotencyKey,
        ReprocessingStatus.valueOf(run.status()),
        created);
  }
}

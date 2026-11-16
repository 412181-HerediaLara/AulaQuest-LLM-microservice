package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CopilotSessionStore;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CopilotSessionStore.ApplyOutcome;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CopilotSessionStore.ApplyTurnResult;
import ar.edu.utn.frc.tup.piv.llm.application.worker.CopilotSessionPurgeWorker;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotAuthor;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotSession;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotStage;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotTurn;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotTurnKind;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotTurnStatus;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Persistencia real de las sesiones y turnos del copiloto (V270). */
class CopilotSessionStoreIT extends AbstractIntegrationIT {

  private static final Instant NOW = Instant.parse("2026-11-16T12:00:00Z");

  @Autowired
  private CopilotSessionStore store;
  @Autowired
  private CopilotSessionPurgeWorker purgeWorker;

  private final List<UUID> courses = new ArrayList<>();

  @AfterEach
  void cleanUp() {
    for (UUID course : courses) {
      jdbc.update("delete from llm.calibration_copilot_sessions where course_cohort_id = ?", course);
    }
    courses.clear();
  }

  @Test
  void aSessionIsCreatedAndReadBackWithItsDraft() {
    UUID org = UUID.randomUUID();
    UUID course = newCourse();
    UUID owner = UUID.randomUUID();
    CopilotSession session = newSession(org, course, owner, null);

    var creation = store.createOrGetActive(session);

    assertThat(creation.created()).isTrue();
    var active = store.findActive(org, owner, course, null).orElseThrow();
    assertThat(active.id()).isEqualTo(session.id());
    assertThat(active.stage()).isEqualTo(CopilotStage.SCOPE);
    assertThat(active.revision()).isZero();
    assertThat(active.turnCount()).isZero();
    assertThat(active.bundleDraft().path("schema_version").asInt()).isEqualTo(2);
    assertThat(active.draftMeta().isObject()).isTrue();
    assertThat(store.find(org, course, session.id())).isPresent();
  }

  @Test
  void aSecondActiveSessionForTheSameTeacherCourseAndChallengeReturnsTheExistingOne() {
    UUID org = UUID.randomUUID();
    UUID course = newCourse();
    UUID owner = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();
    var first = store.createOrGetActive(newSession(org, course, owner, challenge));

    var second = store.createOrGetActive(newSession(org, course, owner, challenge));

    assertThat(second.created()).isFalse();
    assertThat(second.session().id()).isEqualTo(first.session().id());
    assertThat(countSessions(course)).isEqualTo(1);
  }

  @Test
  void courseSessionAndChallengeSessionAreDifferentActiveSessions() {
    UUID org = UUID.randomUUID();
    UUID course = newCourse();
    UUID owner = UUID.randomUUID();

    assertThat(store.createOrGetActive(newSession(org, course, owner, null)).created()).isTrue();
    assertThat(store.createOrGetActive(newSession(org, course, owner, UUID.randomUUID())).created()).isTrue();
    assertThat(countSessions(course)).isEqualTo(2);
  }

  @Test
  void aDoneOrAbandonedSessionAllowsCreatingAnotherOne() {
    UUID org = UUID.randomUUID();
    UUID course = newCourse();
    UUID owner = UUID.randomUUID();
    var first = store.createOrGetActive(newSession(org, course, owner, null)).session();
    assertThat(changeStage(store, org, course, first.id(), 0, CopilotStage.DONE, NOW))
        .isInstanceOf(ApplyOutcome.Applied.class);

    var afterDone = store.createOrGetActive(newSession(org, course, owner, null));
    assertThat(afterDone.created()).isTrue();

    assertThat(store.abandon(org, course, afterDone.session().id())).isTrue();
    var afterAbandon = store.createOrGetActive(newSession(org, course, owner, null));
    assertThat(afterAbandon.created()).isTrue();
    assertThat(store.abandon(org, course, afterAbandon.session().id())).isTrue();
    assertThat(store.abandon(org, course, afterAbandon.session().id())).isFalse();
  }

  @Test
  void anotherOrganizationDoesNotSeeTheSessionNorItsTurns() {
    UUID org = UUID.randomUUID();
    UUID otherOrg = UUID.randomUUID();
    UUID course = newCourse();
    UUID owner = UUID.randomUUID();
    CopilotSession session = store.createOrGetActive(newSession(org, course, owner, null)).session();
    UUID turnId = store.addTeacherTurn(org, course, session.id(), teacherTurn(org, course, null,
        CopilotTurnKind.MESSAGE)).orElseThrow().turn().id();

    assertThat(store.find(otherOrg, course, session.id())).isEmpty();
    assertThat(store.findActive(otherOrg, owner, course, null)).isEmpty();
    assertThat(store.findTurn(otherOrg, course, session.id(), turnId)).isEmpty();
    assertThat(store.recentTurns(otherOrg, course, session.id(), 20)).isEmpty();
    assertThat(store.addTeacherTurn(otherOrg, course, session.id(), teacherTurn(otherOrg, course, null,
        CopilotTurnKind.MESSAGE))).isEmpty();
    assertThat(store.abandon(otherOrg, course, session.id())).isFalse();
    assertThat(store.delete(otherOrg, course, session.id())).isFalse();
    assertThat(store.find(org, course, session.id())).isPresent();
  }

  @Test
  void anotherCourseOfTheSameOrganizationDoesNotSeeTheSession() {
    UUID org = UUID.randomUUID();
    UUID course = newCourse();
    UUID otherCourse = newCourse();
    UUID owner = UUID.randomUUID();
    CopilotSession session = store.createOrGetActive(newSession(org, course, owner, null)).session();

    assertThat(store.find(org, otherCourse, session.id())).isEmpty();
  }

  @Test
  void aTeacherTurnWithAnIdempotencyKeyIsStoredOnceAndReplayedAsTheSameTurn() {
    UUID org = UUID.randomUUID();
    UUID course = newCourse();
    CopilotSession session = store.createOrGetActive(newSession(org, course, UUID.randomUUID(), null)).session();

    var first = store.addTeacherTurn(org, course, session.id(),
        teacherTurn(org, course, "clave-1", CopilotTurnKind.MESSAGE)).orElseThrow();
    var replay = store.addTeacherTurn(org, course, session.id(),
        teacherTurn(org, course, "clave-1", CopilotTurnKind.MESSAGE)).orElseThrow();

    assertThat(first.created()).isTrue();
    assertThat(first.turn().turnNo()).isEqualTo(1);
    assertThat(first.turn().status()).isEqualTo(CopilotTurnStatus.PENDING);
    assertThat(replay.created()).isFalse();
    assertThat(replay.turn().id()).isEqualTo(first.turn().id());
    assertThat(store.recentTurns(org, course, session.id(), 20)).hasSize(1);
  }

  @Test
  void turnNumbersAreSequentialAndRecentTurnsComeOldestFirst() {
    UUID org = UUID.randomUUID();
    UUID course = newCourse();
    CopilotSession session = store.createOrGetActive(newSession(org, course, UUID.randomUUID(), null)).session();
    for (int i = 0; i < 3; i++) {
      store.addTeacherTurn(org, course, session.id(), teacherTurn(org, course, null, CopilotTurnKind.MANUAL_EDIT));
    }

    List<CopilotTurn> recent = store.recentTurns(org, course, session.id(), 2);

    assertThat(recent).extracting(CopilotTurn::turnNo).containsExactly(2, 3);
  }

  @Test
  void aRunningTurnBecomesFailedWithItsCodeAndNoLongerCountsAsInFlight() {
    UUID org = UUID.randomUUID();
    UUID course = newCourse();
    CopilotSession session = store.createOrGetActive(newSession(org, course, UUID.randomUUID(), null)).session();
    CopilotTurn turn = store.addTeacherTurn(org, course, session.id(),
        teacherTurn(org, course, null, CopilotTurnKind.MESSAGE)).orElseThrow().turn();
    assertThat(store.hasInFlightTurn(session.id())).isTrue();

    assertThat(store.markRunning(turn.id(), "DRAFTING", JsonNodeFactory.instance.objectNode()
        .put("current", 1).put("total", 4))).isTrue();
    var running = store.findTurn(org, course, session.id(), turn.id()).orElseThrow();
    assertThat(running.status()).isEqualTo(CopilotTurnStatus.RUNNING);
    assertThat(running.phase()).isEqualTo("DRAFTING");
    assertThat(running.progress().path("total").asInt()).isEqualTo(4);

    assertThat(store.markFailed(turn.id(), "COPILOT_PROVIDER_UNAVAILABLE")).isTrue();
    var failed = store.findTurn(org, course, session.id(), turn.id()).orElseThrow();
    assertThat(failed.status()).isEqualTo(CopilotTurnStatus.FAILED);
    assertThat(failed.errorCode()).isEqualTo("COPILOT_PROVIDER_UNAVAILABLE");
    assertThat(store.hasInFlightTurn(session.id())).isFalse();
    assertThat(store.markFailed(turn.id(), "OTRO")).isFalse();
  }

  @Test
  void aFailedTurnIsRequeuedWithTheSameIdAndNewJobOnlyWhileItIsFailed() {
    UUID org = UUID.randomUUID();
    UUID course = newCourse();
    CopilotSession session = store.createOrGetActive(newSession(org, course, UUID.randomUUID(), null)).session();
    CopilotTurn turn = store.addTeacherTurn(org, course, session.id(),
        teacherTurn(org, course, "clave-1", CopilotTurnKind.MESSAGE)).orElseThrow().turn();
    UUID firstJob = UUID.randomUUID();
    jdbc.update("update llm.calibration_copilot_turns set job_id = ? where id = ?", firstJob, turn.id());
    store.markRunning(turn.id(), "VALIDATING", JsonNodeFactory.instance.objectNode().put("current", 2));
    store.markFailed(turn.id(), "COPILOT_INVALID_RESPONSE");
    assertThat(store.hasInFlightTurn(session.id())).isFalse();

    UUID secondJob = UUID.randomUUID();
    assertThat(store.requeueFailedTurn(org, course, session.id(), turn.id(), secondJob)).isTrue();

    var requeued = store.findTurn(org, course, session.id(), turn.id()).orElseThrow();
    assertThat(requeued.status()).isEqualTo(CopilotTurnStatus.PENDING);
    assertThat(requeued.errorCode()).isNull();
    assertThat(requeued.phase()).isNull();
    assertThat(requeued.progress()).isNull();
    assertThat(requeued.jobId()).isEqualTo(secondJob);
    assertThat(requeued.idempotencyKey()).isEqualTo("clave-1");
    assertThat(store.hasInFlightTurn(session.id())).isTrue();
    // El reintento no suma revisión ni mensajes: la sesión sigue igual.
    var unchanged = store.find(org, course, session.id()).orElseThrow();
    assertThat(unchanged.revision()).isZero();
    assertThat(unchanged.turnCount()).isZero();
    // Un turno que ya no está FAILED no se vuelve a encolar.
    assertThat(store.requeueFailedTurn(org, course, session.id(), turn.id(), UUID.randomUUID())).isFalse();
    assertThat(store.findTurn(org, course, session.id(), turn.id()).orElseThrow().jobId()).isEqualTo(secondJob);
  }

  @Test
  void aTurnOfAnotherOrganizationOrCourseIsNotRequeued() {
    UUID org = UUID.randomUUID();
    UUID course = newCourse();
    CopilotSession session = store.createOrGetActive(newSession(org, course, UUID.randomUUID(), null)).session();
    CopilotTurn turn = store.addTeacherTurn(org, course, session.id(),
        teacherTurn(org, course, null, CopilotTurnKind.MESSAGE)).orElseThrow().turn();
    store.markFailed(turn.id(), "COPILOT_PROVIDER_UNAVAILABLE");

    assertThat(store.requeueFailedTurn(UUID.randomUUID(), course, session.id(), turn.id(), UUID.randomUUID()))
        .isFalse();
    assertThat(store.requeueFailedTurn(org, newCourse(), session.id(), turn.id(), UUID.randomUUID())).isFalse();
    assertThat(store.findTurn(org, course, session.id(), turn.id()).orElseThrow().status())
        .isEqualTo(CopilotTurnStatus.FAILED);
  }

  @Test
  void aTurnResultIsAppliedWithTheCurrentRevisionAndOnlyMessagesConsumeTheLimit() {
    UUID org = UUID.randomUUID();
    UUID course = newCourse();
    CopilotSession session = store.createOrGetActive(newSession(org, course, UUID.randomUUID(), null)).session();
    CopilotTurn request = store.addTeacherTurn(org, course, session.id(),
        teacherTurn(org, course, null, CopilotTurnKind.MESSAGE)).orElseThrow().turn();
    CopilotTurn reply = copilotReply(org, course, CopilotTurnKind.MESSAGE);
    JsonNode bundle = JsonNodeFactory.instance.objectNode().put("schema_version", 2).put("kind", "COURSE");

    var outcome = store.applyTurnResult(new ApplyTurnResult(org, course, session.id(), 0, request.id(), reply,
        bundle, null, CopilotStage.FOCUS, NOW));

    assertThat(outcome).isInstanceOf(ApplyOutcome.Applied.class);
    var applied = (ApplyOutcome.Applied) outcome;
    assertThat(applied.session().revision()).isEqualTo(1);
    assertThat(applied.session().turnCount()).isEqualTo(1);
    assertThat(applied.session().stage()).isEqualTo(CopilotStage.FOCUS);
    assertThat(applied.session().bundleDraft().path("kind").asText()).isEqualTo("COURSE");
    assertThat(applied.session().expiresAt()).isEqualTo(CopilotPolicy.expiresAfter(NOW));
    assertThat(applied.turn().turnNo()).isEqualTo(2);
    assertThat(store.findTurn(org, course, session.id(), request.id()).orElseThrow().status())
        .isEqualTo(CopilotTurnStatus.SUCCEEDED);

    var manual = store.applyTurnResult(new ApplyTurnResult(org, course, session.id(), 1, null,
        teacherTurn(org, course, null, CopilotTurnKind.MANUAL_EDIT), null, null, null, NOW));
    var afterManual = ((ApplyOutcome.Applied) manual).session();
    assertThat(afterManual.revision()).isEqualTo(2);
    assertThat(afterManual.turnCount()).isEqualTo(1);
    assertThat(afterManual.stage()).isEqualTo(CopilotStage.FOCUS);
  }

  @Test
  void aStaleRevisionIsAConflictAndChangesNothing() {
    UUID org = UUID.randomUUID();
    UUID course = newCourse();
    CopilotSession session = store.createOrGetActive(newSession(org, course, UUID.randomUUID(), null)).session();
    changeStage(store, org, course, session.id(), 0, CopilotStage.FOCUS, NOW);
    CopilotTurn request = store.addTeacherTurn(org, course, session.id(),
        teacherTurn(org, course, null, CopilotTurnKind.MESSAGE)).orElseThrow().turn();
    JsonNode bundle = JsonNodeFactory.instance.objectNode().put("kind", "CHANGED");

    var outcome = store.applyTurnResult(new ApplyTurnResult(org, course, session.id(), 0, request.id(),
        copilotReply(org, course, CopilotTurnKind.MESSAGE), bundle, null, CopilotStage.CRITERIA, NOW));

    assertThat(outcome).isEqualTo(new ApplyOutcome.RevisionConflict(1));
    var current = store.find(org, course, session.id()).orElseThrow();
    assertThat(current.revision()).isEqualTo(1);
    assertThat(current.stage()).isEqualTo(CopilotStage.FOCUS);
    assertThat(current.turnCount()).isZero();
    assertThat(current.bundleDraft().has("kind")).isFalse();
    assertThat(store.findTurn(org, course, session.id(), request.id()).orElseThrow().status())
        .isEqualTo(CopilotTurnStatus.PENDING);
    assertThat(store.recentTurns(org, course, session.id(), 20)).hasSize(1);
  }

  @Test
  void aChangeInAnotherOrganizationIsNotFound() {
    UUID org = UUID.randomUUID();
    UUID course = newCourse();
    CopilotSession session = store.createOrGetActive(newSession(org, course, UUID.randomUUID(), null)).session();

    var outcome = changeStage(store, UUID.randomUUID(), course, session.id(), 0, CopilotStage.FOCUS, NOW);

    assertThat(outcome).isInstanceOf(ApplyOutcome.NotFound.class);
  }

  @Test
  void deletingASessionRemovesItsTurns() {
    UUID org = UUID.randomUUID();
    UUID course = newCourse();
    CopilotSession session = store.createOrGetActive(newSession(org, course, UUID.randomUUID(), null)).session();
    store.addTeacherTurn(org, course, session.id(), teacherTurn(org, course, null, CopilotTurnKind.MESSAGE));

    assertThat(store.delete(org, course, session.id())).isTrue();
    assertThat(jdbc.queryForObject("select count(*) from llm.calibration_copilot_turns where session_id = ?",
        Integer.class, session.id())).isZero();
  }

  @Test
  void thePurgeRemovesExpiredSessionsWithTheirTurnsAndKeepsTheActiveOne() {
    UUID org = UUID.randomUUID();
    UUID course = newCourse();
    UUID owner = UUID.randomUUID();
    CopilotSession expired = store.createOrGetActive(newSession(org, course, owner, null)).session();
    store.addTeacherTurn(org, course, expired.id(), teacherTurn(org, course, null, CopilotTurnKind.MESSAGE));
    jdbc.update("update llm.calibration_copilot_sessions set expires_at = now() - interval '1 day' where id = ?",
        expired.id());
    CopilotSession active = store.createOrGetActive(newSession(org, course, UUID.randomUUID(), null)).session();

    int purged = store.purgeExpired(Instant.now());

    assertThat(purged).isGreaterThanOrEqualTo(1);
    assertThat(store.find(org, course, expired.id())).isEmpty();
    assertThat(jdbc.queryForObject("select count(*) from llm.calibration_copilot_turns where session_id = ?",
        Integer.class, expired.id())).isZero();
    assertThat(store.find(org, course, active.id())).isPresent();
  }

  @Test
  void thePurgeWorkerDelegatesToTheStoreAndCountsWhatItDeleted() {
    UUID org = UUID.randomUUID();
    UUID course = newCourse();
    CopilotSession session = store.createOrGetActive(newSession(org, course, UUID.randomUUID(), null)).session();
    jdbc.update("update llm.calibration_copilot_sessions set expires_at = now() - interval '1 hour' where id = ?",
        session.id());

    assertThat(purgeWorker.purge()).isGreaterThanOrEqualTo(1);
    assertThat(store.find(org, course, session.id())).isEmpty();
  }

  @Test
  void theKindCheckOfAuthoringJobsAcceptsCopilotTurnAndStillRejectsUnknownKinds() {
    UUID course = newCourse();
    UUID org = UUID.randomUUID();

    assertThat(insertAuthoringJob(org, course, "COPILOT_TURN")).isEqualTo(1);
    assertThatThrownBy(() -> insertAuthoringJob(org, course, "KIND_QUE_NO_EXISTE"))
        .hasMessageContaining("evaluator_authoring_jobs_kind_check");
  }

  private int insertAuthoringJob(UUID org, UUID course, String kind) {
    return jdbc.update("insert into llm.evaluator_authoring_jobs (organization_id, course_cohort_id, requested_by,"
        + " kind, input, idempotency_key, request_hash, request_id, traceparent)"
        + " values (?, ?, ?, ?, '{}'::jsonb, ?, ?, ?, ?)",
        org, course, UUID.randomUUID(), kind, UUID.randomUUID(), "h", "req", null);
  }

  private UUID newCourse() {
    UUID course = UUID.randomUUID();
    courses.add(course);
    return course;
  }

  private int countSessions(UUID course) {
    Integer count = jdbc.queryForObject("select count(*) from llm.calibration_copilot_sessions where course_cohort_id = ?",
        Integer.class, course);
    return count == null ? 0 : count;
  }

  private static CopilotSession newSession(UUID org, UUID course, UUID owner, UUID challenge) {
    return new CopilotSession(UUID.randomUUID(), org, course, challenge, owner, CopilotStage.SCOPE,
        JsonNodeFactory.instance.objectNode().put("schema_version", 2),
        JsonNodeFactory.instance.objectNode(), 0, 0, NOW, NOW, CopilotPolicy.expiresAfter(NOW));
  }

  private static CopilotTurn teacherTurn(UUID org, UUID course, String key, CopilotTurnKind kind) {
    return new CopilotTurn(UUID.randomUUID(), UUID.randomUUID(), org, course, 0, CopilotAuthor.TEACHER, kind,
        "hola", null, null, null, CopilotTurnStatus.PENDING, null, null, null, null, null, key, NOW, NOW);
  }

  private static CopilotTurn copilotReply(UUID org, UUID course, CopilotTurnKind kind) {
    return new CopilotTurn(UUID.randomUUID(), UUID.randomUUID(), org, course, 0, CopilotAuthor.COPILOT, kind,
        "respuesta", null, null, null, CopilotTurnStatus.SUCCEEDED, null, null, null, null, null, null, NOW, NOW);
  }

  /** Cambia la etapa de la sesión con bloqueo optimista, sin agregar turno. */
  private static ApplyOutcome changeStage(CopilotSessionStore store, UUID org, UUID course,
      UUID sessionId, long revision, CopilotStage stage, Instant now) {
    return store.applyTurnResult(new ApplyTurnResult(org, course, sessionId, revision, null, null, null, null,
        stage, now));
  }
}

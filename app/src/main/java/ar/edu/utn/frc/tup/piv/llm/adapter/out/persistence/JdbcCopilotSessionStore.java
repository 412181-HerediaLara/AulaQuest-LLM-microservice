package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CopilotSessionStore;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotAuthor;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotSession;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotStage;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotTurn;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotTurnKind;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotTurnStatus;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/**
 * JDBC de las sesiones y turnos del copiloto. Toda consulta filtra por
 * organización y curso. Las operaciones que escriben varias filas van en una
 * transacción; las que cambian una sesión bloquean su fila antes de leer o
 * asignar números de turno.
 */
@Repository
public class JdbcCopilotSessionStore implements CopilotSessionStore {

  /** Columnas de la sesión, en el orden que lee {@link #mapSession}. */
  private static final String SESSION_COLUMNS = "id, organization_id, course_cohort_id, challenge_id,"
      + " owner_user_id, stage, bundle_draft::text as bundle_draft, draft_meta::text as draft_meta,"
      + " revision, turn_count, created_at, updated_at, expires_at";
  /** Columnas del turno, en el orden que lee {@link #mapTurn}. */
  private static final String TURN_COLUMNS = "id, session_id, organization_id, course_cohort_id, turn_no,"
      + " author, kind, text, patch::text as patch, quick_options::text as quick_options, focus, status,"
      + " error_code, phase, progress::text as progress, stage_suggestion, job_id, idempotency_key,"
      + " created_at, updated_at";
  /** Prefijo de las consultas de lectura. */
  private static final String SELECT = "select ";
  /** Etapas que ya no son activas, en SQL. */
  private static final String TERMINAL_STAGES = "('DONE', 'ABANDONED')";
  /** Estados de un turno que todavía no terminó. */
  private static final String IN_FLIGHT = "('PENDING', 'RUNNING')";
  /** Sesión del curso sin desafío; el nulo usa IS NOT DISTINCT FROM. */
  private static final String SAME_CHALLENGE = "challenge_id is not distinct from cast(? as uuid)";

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;
  /** Serialización de los campos jsonb. */
  private final ObjectMapper mapper;

  /**
   * @param jdbcParam acceso JDBC
   * @param mapperParam serialización de los campos jsonb
   */
  public JdbcCopilotSessionStore(JdbcTemplate jdbcParam, ObjectMapper mapperParam) {
    this.jdbc = jdbcParam;
    this.mapper = mapperParam;
  }

  /** {@inheritDoc} */
  @Override
  public Creation createOrGetActive(CopilotSession session) {
    int inserted = jdbc.update("""
        insert into llm.calibration_copilot_sessions (id, organization_id, course_cohort_id, challenge_id,
          owner_user_id, stage, bundle_draft, draft_meta, revision, turn_count, created_at, updated_at, expires_at)
        values (?, ?, ?, ?, ?, ?, cast(? as jsonb), cast(? as jsonb), ?, ?, ?, ?, ?)
        on conflict do nothing""",
        session.id(), session.organizationId(), session.courseCohortId(), session.challengeId(),
        session.ownerUserId(), session.stage().name(), json(session.bundleDraft()), json(session.draftMeta()),
        session.revision(), session.turnCount(), ts(session.createdAt()), ts(session.updatedAt()),
        ts(session.expiresAt()));
    if (inserted != 0) {
      return new Creation(session, true);
    }
    return findActive(session.organizationId(), session.ownerUserId(), session.courseCohortId(),
        session.challengeId())
        .map(existing -> new Creation(existing, false))
        .orElseThrow(() -> new IllegalStateException("La sesión activa del copiloto cambió mientras se creaba"));
  }

  /** {@inheritDoc} */
  @Override
  public Optional<CopilotSession> findActive(UUID organizationId, UUID ownerUserId, UUID courseCohortId,
      UUID challengeId) {
    return first(jdbc.query(SELECT + SESSION_COLUMNS + " from llm.calibration_copilot_sessions"
        + " where organization_id = ? and owner_user_id = ? and course_cohort_id = ? and " + SAME_CHALLENGE
        + " and stage not in " + TERMINAL_STAGES,
        (rs, row) -> mapSession(rs), organizationId, ownerUserId, courseCohortId, challengeId));
  }

  /** {@inheritDoc} */
  @Override
  public Optional<CopilotSession> find(UUID organizationId, UUID courseCohortId, UUID sessionId) {
    return first(jdbc.query(SELECT + SESSION_COLUMNS + " from llm.calibration_copilot_sessions"
        + " where id = ? and organization_id = ? and course_cohort_id = ?",
        (rs, row) -> mapSession(rs), sessionId, organizationId, courseCohortId));
  }

  /** {@inheritDoc} */
  @Override
  @Transactional
  public Optional<TurnInsert> addTeacherTurn(UUID organizationId, UUID courseCohortId, UUID sessionId,
      CopilotTurn turn) {
    if (!lockSession(organizationId, courseCohortId, sessionId)) {
      return Optional.empty();
    }
    if (turn.idempotencyKey() != null) {
      Optional<CopilotTurn> existing = first(jdbc.query(SELECT + TURN_COLUMNS + " from"
          + " llm.calibration_copilot_turns where session_id = ? and idempotency_key = ?",
          (rs, row) -> mapTurn(rs), sessionId, turn.idempotencyKey()));
      if (existing.isPresent()) {
        return Optional.of(new TurnInsert(existing.get(), false));
      }
    }
    int turnNo = nextTurnNo(sessionId);
    CopilotTurn stored = withTurnNo(turn, sessionId, organizationId, courseCohortId, turnNo);
    insertTurn(stored);
    return Optional.of(new TurnInsert(stored, true));
  }

  /** {@inheritDoc} */
  @Override
  public Optional<CopilotTurn> findTurn(UUID organizationId, UUID courseCohortId, UUID sessionId, UUID turnId) {
    return first(jdbc.query(SELECT + TURN_COLUMNS + " from llm.calibration_copilot_turns"
        + " where id = ? and session_id = ? and organization_id = ? and course_cohort_id = ?",
        (rs, row) -> mapTurn(rs), turnId, sessionId, organizationId, courseCohortId));
  }

  /** {@inheritDoc} */
  @Override
  public List<CopilotTurn> recentTurns(UUID organizationId, UUID courseCohortId, UUID sessionId, int limit) {
    List<CopilotTurn> newestFirst = jdbc.query(SELECT + TURN_COLUMNS + " from llm.calibration_copilot_turns"
        + " where session_id = ? and organization_id = ? and course_cohort_id = ?"
        + " order by turn_no desc limit ?",
        (rs, row) -> mapTurn(rs), sessionId, organizationId, courseCohortId, limit);
    List<CopilotTurn> oldestFirst = new ArrayList<>(newestFirst);
    Collections.reverse(oldestFirst);
    return oldestFirst;
  }

  /** {@inheritDoc} */
  @Override
  public boolean markRunning(UUID turnId, String phase, JsonNode progress) {
    return jdbc.update("update llm.calibration_copilot_turns set status = 'RUNNING', phase = ?,"
        + " progress = cast(? as jsonb), updated_at = now() where id = ? and status in " + IN_FLIGHT,
        phase, json(progress), turnId) == 1;
  }

  /** {@inheritDoc} */
  @Override
  public boolean attachJob(UUID turnId, UUID jobId) {
    return jdbc.update("update llm.calibration_copilot_turns set job_id = ? where id = ?", jobId, turnId) == 1;
  }

  /** {@inheritDoc} */
  @Override
  public boolean markFailed(UUID turnId, String errorCode) {
    return jdbc.update("update llm.calibration_copilot_turns set status = 'FAILED', error_code = ?,"
        + " phase = null, progress = null, updated_at = now() where id = ? and status in " + IN_FLIGHT,
        errorCode, turnId) == 1;
  }

  /** {@inheritDoc} */
  @Override
  public boolean requeueFailedTurn(UUID organizationId, UUID courseCohortId, UUID sessionId, UUID turnId,
      UUID jobId) {
    return jdbc.update("update llm.calibration_copilot_turns set status = 'PENDING', error_code = null,"
        + " phase = null, progress = null, job_id = ?, updated_at = now()"
        + " where id = ? and session_id = ? and organization_id = ? and course_cohort_id = ? and status = 'FAILED'",
        jobId, turnId, sessionId, organizationId, courseCohortId) == 1;
  }

  /** {@inheritDoc} */
  @Override
  public boolean hasInFlightTurn(UUID sessionId) {
    Integer count = jdbc.queryForObject("select count(*) from llm.calibration_copilot_turns"
        + " where session_id = ? and status in " + IN_FLIGHT, Integer.class, sessionId);
    return count != null && count > 0;
  }

  /** {@inheritDoc} */
  @Override
  @Transactional
  public ApplyOutcome applyTurnResult(ApplyTurnResult command) {
    // Primero la sesión: el UPDATE bloquea la fila y valida la revisión.
    int consumes = command.appended() != null && command.appended().kind().consumesMessageLimit() ? 1 : 0;
    int updated = jdbc.update("""
        update llm.calibration_copilot_sessions set
          stage = coalesce(cast(? as text), stage),
          bundle_draft = coalesce(cast(? as jsonb), bundle_draft),
          draft_meta = coalesce(cast(? as jsonb), draft_meta),
          revision = revision + 1,
          turn_count = turn_count + ?,
          updated_at = ?,
          expires_at = ?
        where id = ? and organization_id = ? and course_cohort_id = ? and revision = ?""",
        command.stage() == null ? null : command.stage().name(), json(command.bundleDraft()),
        json(command.draftMeta()), consumes, ts(command.now()), ts(CopilotPolicy.expiresAfter(command.now())),
        command.sessionId(), command.organizationId(), command.courseCohortId(), command.expectedRevision());
    if (updated == 0) {
      return jdbc.<ApplyOutcome>query("select revision from llm.calibration_copilot_sessions"
          + " where id = ? and organization_id = ? and course_cohort_id = ?",
          (rs, row) -> new ApplyOutcome.RevisionConflict(rs.getLong("revision")),
          command.sessionId(), command.organizationId(), command.courseCohortId())
          .stream().findFirst().orElseGet(ApplyOutcome.NotFound::new);
    }
    if (command.requestTurnId() != null) {
      jdbc.update("update llm.calibration_copilot_turns set status = 'SUCCEEDED', phase = null,"
          + " progress = null, error_code = null, updated_at = now()"
          + " where id = ? and session_id = ? and status in " + IN_FLIGHT,
          command.requestTurnId(), command.sessionId());
    }
    CopilotTurn appended = null;
    if (command.appended() != null) {
      appended = withTurnNo(command.appended(), command.sessionId(), command.organizationId(),
          command.courseCohortId(), nextTurnNo(command.sessionId()));
      insertTurn(appended);
    }
    CopilotSession session = find(command.organizationId(), command.courseCohortId(), command.sessionId())
        .orElseThrow(() -> new IllegalStateException("La sesión del copiloto desapareció dentro de la transacción"));
    return new ApplyOutcome.Applied(session, appended);
  }

  /** {@inheritDoc} */
  @Override
  public boolean abandon(UUID organizationId, UUID courseCohortId, UUID sessionId) {
    return jdbc.update("update llm.calibration_copilot_sessions set stage = 'ABANDONED', updated_at = now()"
        + " where id = ? and organization_id = ? and course_cohort_id = ? and stage not in " + TERMINAL_STAGES,
        sessionId, organizationId, courseCohortId) == 1;
  }

  /** {@inheritDoc} */
  @Override
  public boolean delete(UUID organizationId, UUID courseCohortId, UUID sessionId) {
    return jdbc.update("delete from llm.calibration_copilot_sessions"
        + " where id = ? and organization_id = ? and course_cohort_id = ?",
        sessionId, organizationId, courseCohortId) == 1;
  }

  /** {@inheritDoc} */
  @Override
  public int purgeExpired(Instant now) {
    return jdbc.update("delete from llm.calibration_copilot_sessions where expires_at < ?", ts(now));
  }

  /**
   * Bloquea la fila de la sesión para que dos escrituras no asignen el mismo
   * número de turno.
   * @param organizationId organización dueña de la sesión
   * @param courseCohortId curso-cohorte de la sesión
   * @param sessionId sesión a bloquear
   * @return si la sesión existe en esa organización y curso
   */
  private boolean lockSession(UUID organizationId, UUID courseCohortId, UUID sessionId) {
    return !jdbc.queryForList("select id from llm.calibration_copilot_sessions"
        + " where id = ? and organization_id = ? and course_cohort_id = ? for update",
        UUID.class, sessionId, organizationId, courseCohortId).isEmpty();
  }

  /**
   * @param sessionId sesión
   * @return el número del próximo turno
   */
  private int nextTurnNo(UUID sessionId) {
    Integer max = jdbc.queryForObject("select coalesce(max(turn_no), 0) from llm.calibration_copilot_turns"
        + " where session_id = ?", Integer.class, sessionId);
    return (max == null ? 0 : max) + 1;
  }

  /**
   * Inserta un turno ya numerado.
   * @param turn turno con su número asignado
   */
  private void insertTurn(CopilotTurn turn) {
    jdbc.update("""
        insert into llm.calibration_copilot_turns (id, session_id, organization_id, course_cohort_id, turn_no,
          author, kind, text, patch, quick_options, focus, status, error_code, phase, progress,
          stage_suggestion, job_id, idempotency_key, created_at, updated_at)
        values (?, ?, ?, ?, ?, ?, ?, ?, cast(? as jsonb), cast(? as jsonb), ?, ?, ?, ?, cast(? as jsonb), ?, ?, ?, ?, ?)""",
        turn.id(), turn.sessionId(), turn.organizationId(), turn.courseCohortId(), turn.turnNo(),
        turn.author().name(), turn.kind().name(), turn.text(), json(turn.patch()), json(turn.quickOptions()),
        turn.focus(), turn.status().name(), turn.errorCode(), turn.phase(), json(turn.progress()),
        turn.stageSuggestion(), turn.jobId(), turn.idempotencyKey(), ts(turn.createdAt()), ts(turn.updatedAt()));
  }

  /**
   * @param turn turno original
   * @param sessionId sesión del turno
   * @param organizationId organización de la sesión
   * @param courseCohortId curso-cohorte de la sesión
   * @param turnNo número a asignar
   * @return el turno con ese número
   */
  private static CopilotTurn withTurnNo(CopilotTurn turn, UUID sessionId, UUID organizationId, UUID courseCohortId,
      int turnNo) {
    return new CopilotTurn(turn.id(), sessionId, organizationId, courseCohortId, turnNo, turn.author(),
        turn.kind(), turn.text(), turn.patch(), turn.quickOptions(), turn.focus(), turn.status(),
        turn.errorCode(), turn.phase(), turn.progress(), turn.stageSuggestion(), turn.jobId(),
        turn.idempotencyKey(), turn.createdAt(), turn.updatedAt());
  }

  private CopilotSession mapSession(ResultSet rs) throws SQLException {
    return new CopilotSession(
        rs.getObject("id", UUID.class),
        rs.getObject("organization_id", UUID.class),
        rs.getObject("course_cohort_id", UUID.class),
        rs.getObject("challenge_id", UUID.class),
        rs.getObject("owner_user_id", UUID.class),
        CopilotStage.valueOf(rs.getString("stage")),
        parse(rs.getString("bundle_draft")),
        parse(rs.getString("draft_meta")),
        rs.getLong("revision"),
        rs.getInt("turn_count"),
        rs.getTimestamp("created_at").toInstant(),
        rs.getTimestamp("updated_at").toInstant(),
        rs.getTimestamp("expires_at").toInstant());
  }

  private CopilotTurn mapTurn(ResultSet rs) throws SQLException {
    return new CopilotTurn(
        rs.getObject("id", UUID.class),
        rs.getObject("session_id", UUID.class),
        rs.getObject("organization_id", UUID.class),
        rs.getObject("course_cohort_id", UUID.class),
        rs.getInt("turn_no"),
        CopilotAuthor.valueOf(rs.getString("author")),
        CopilotTurnKind.valueOf(rs.getString("kind")),
        rs.getString("text"),
        parse(rs.getString("patch")),
        parse(rs.getString("quick_options")),
        rs.getString("focus"),
        CopilotTurnStatus.valueOf(rs.getString("status")),
        rs.getString("error_code"),
        rs.getString("phase"),
        parse(rs.getString("progress")),
        rs.getString("stage_suggestion"),
        rs.getObject("job_id", UUID.class),
        rs.getString("idempotency_key"),
        rs.getTimestamp("created_at").toInstant(),
        rs.getTimestamp("updated_at").toInstant());
  }

  /**
   * Serializa un campo jsonb.
   * @param node campo a serializar; puede ser nulo
   * @return el JSON de un campo jsonb, o {@code null} si el campo no cambia
   */
  private String json(JsonNode node) {
    if (node == null) {
      return null;
    }
    try {
      return mapper.writeValueAsString(node);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("No se pudo serializar un campo del copiloto", e);
    }
  }

  /**
   * Lee un campo jsonb.
   * @param text JSON guardado; puede ser nulo
   * @return el nodo de un campo jsonb, o {@code null}
   */
  private JsonNode parse(String text) {
    if (text == null) {
      return null;
    }
    try {
      return mapper.readTree(text);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("Campo jsonb del copiloto inválido", e);
    }
  }

  private static Timestamp ts(Instant instant) {
    return instant == null ? null : Timestamp.from(instant);
  }

  private static <T> Optional<T> first(List<T> rows) {
    return rows.stream().findFirst();
  }
}

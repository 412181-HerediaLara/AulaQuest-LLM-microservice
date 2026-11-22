package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CalibrationConflictException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Dimension;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.HistoricalCalibrationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationRunExecutionPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationRunQueuePort;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.security.SecureRandom;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Durable PAR-14 executions; provider traffic intentionally stays outside this
 * adapter. */
@Repository
public class CalibrationRunRepository implements ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationOrphanRunPort,
    ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationRunHistoryPort,
    ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationRunFailurePort,
    ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationRunTargetsPort,
    ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationRunDeploymentPort,
    CalibrationRunQueuePort, CalibrationRunExecutionPort,
    ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationRunFundingPort {
  /** Expected affected row count for a single-run update. */
  private static final int EXPECTED_SINGLE_ROW_UPDATE = 1;
  /** Escala decimal usada para el error promedio por dimensión. */
  private static final int DIMENSION_ERROR_SCALE = 4;
  /** Prefijo repetido de los `insert into` de este repositorio. */
  private static final String INSERT_INTO = "insert into";
  /** Columna `finished_at` de `llm.calibration_runs`. */
  private static final String FINISHED_AT = "finished_at";
  /** Columna `weight` de las dimensiones de rúbrica. */
  private static final String WEIGHT = "weight";
  /** Columna `rubric_version_id` de las corridas y sus consultas. */
  private static final String RUBRIC_VERSION_ID = "rubric_version_id";
  /** Valor de rúbrica modular con dimensiones custom del curso. */
  private static final String MODULAR_CUSTOM = "MODULAR_CUSTOM";
  /** Capacidad inicial del texto acumulado de la rúbrica (5 dimensiones
   * típicas). */
  private static final int RUBRIC_TEXT_INITIAL_CAPACITY = 512;

  /**
   * Organización de una corrida (alias r): la que guardó o, si no la guardó,
   *     la de su key.
   */
  private static final String RUN_ORGANIZATION = "coalesce(r.organization_id,(select c.organization_id"
      + " from llm.model_deployments d join llm.provider_credentials c on c.id=d.credential_id"
      + " where d.id=r.model_deployment_id))";

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;

  /** Serializa/deserializa columnas JSON de la corrida (scores, errores,
   * políticas). */
  private final ObjectMapper json;

  /** Semillas de 32 bits de las corridas del borrador (las que aceptan los
   * SDK). */
  private final SecureRandom random = new SecureRandom();

  /** Organización de quien encola una corrida institucional. */
  private final OrganizationScopeContext organizations;

  /** @param jdbcParam plantilla JDBC del datasource propio del servicio.
   * @param jsonParam serializador de columnas JSON.
   * @param organizationsParam organización de quien encola corridas
   *     institucionales */
  public CalibrationRunRepository(JdbcTemplate jdbcParam, ObjectMapper jsonParam,
      OrganizationScopeContext organizationsParam) {
    this.jdbc = jdbcParam;
    this.json = jsonParam;
    this.organizations = organizationsParam;
  }

  /** Links the compiled effective profile to one immutable calibration run.
   * @param runId calibration run
   * @param profileSnapshotId compiled profile snapshot
   */
  public void bindEffectiveProfile(UUID runId, UUID profileSnapshotId) {
    int updated = jdbc.update("update llm.calibration_runs set profile_snapshot_id=? where id=?",
        profileSnapshotId, runId);
    if (updated != EXPECTED_SINGLE_ROW_UPDATE) {
      throw new IllegalStateException("CALIBRATION_RUN_PROFILE_LINK_FAILED");
    }
  }

  /** Loads the compiled profile captured for one run.
   * @param runId calibration run
   * @return immutable hash and canonical profile, if linked
   */
  public Optional<EffectiveProfileSnapshot> effectiveProfile(UUID runId) {
    return jdbc.query("select s.profile_hash,s.profile_content::text as profile_content "
        + "from llm.calibration_runs r join llm.evaluation_profile_snapshots s "
        + "on s.id=r.profile_snapshot_id where r.id=?",
        (rs, row) -> new EffectiveProfileSnapshot(rs.getString("profile_hash"),
            rs.getString("profile_content")), runId).stream().findFirst();
  }

  /** Compiled profile attached to a run.
   * @param profileHash canonical profile digest
   * @param canonicalContent serialized immutable profile
   */
  public record EffectiveProfileSnapshot(String profileHash, String canonicalContent) { }

  /** Qué calibrar: rúbrica, golden set y modelo candidato.
   * @param rubric versión de rúbrica a calibrar
   * @param golden versión de golden set a calibrar
   * @param deployment modelo candidato a calibrar */
  public record CalibrationTarget(UUID rubric, UUID golden, UUID deployment) { }

  /** @param course curso propietario de la corrida.
   * @param target rúbrica, golden set y modelo candidato a calibrar.
   * @param key clave de idempotencia.
   * @param actor usuario que encola la corrida.
   * @return la corrida creada o la ya existente con esa clave. */
  public Run create(UUID course, CalibrationTarget target, UUID key, UUID actor) {
    return createCourse(course, target, key, actor);
  }

  /** @param course curso propietario de la corrida.
   * @param target rúbrica, golden set y modelo candidato a calibrar.
   * @param key clave de idempotencia.
   * @param actor usuario que encola la corrida.
   * @return la corrida creada o la ya existente con esa clave.
   * @throws IllegalStateException si la rúbrica o el golden set no están */
  public Run createCourse(UUID course, CalibrationTarget target, UUID key, UUID actor) {
    Run old = findKey(course, key).orElse(null);
    if (old != null) {
      return old;
    }
    UUID id = UUID.randomUUID();
    int n =
        jdbc.update(
            INSERT_INTO
                + " llm.calibration_runs(id,course_id,rubric_version_id,golden_set_version_id,model_deployment_id,"
                + "reason,created_by_user_id,idempotency_key,stage) select ?,?,?,?,?,"
                + " 'MANUAL',?,?,'COURSE' where exists(select 1 from llm.rubric_version_v2 v join"
                + " llm.rubric_families f on f.id=v.family_id where v.id=? and v.state='PUBLISHED'"
                + " and f.scope='COURSE' and f.deleted_at is null and f.course_id=?) and exists(select 1 from"
                + " llm.golden_set_versions v join llm.golden_set_families f on f.id=v.family_id"
                + " where v.id=? and v.state='PUBLISHED' and f.scope='COURSE' and f.course_id=?)",
            id,
            course,
            target.rubric(),
            target.golden(),
            target.deployment(),
            actor,
            key,
            target.rubric(),
            course,
            target.golden(),
            course);
    if (n == 0) {
      throw new CalibrationConflictException(
          "CALIBRATION_VERSIONS_NOT_PUBLISHED", "Las versiones publicadas no pertenecen al curso");
    }
    return byId(id).orElseThrow();
  }

  /** @param course course owning the draft
   * @param draftId validated draft identifier
   * @param target rubric, golden set, and model
   * @param key idempotency key
   * @param actor enqueuing user
   * @return the run of the draft, con su semilla (la existente si la hay) */
  public Run createDraftRun(UUID course, UUID draftId, CalibrationTarget target, UUID key, UUID actor) {
    Run existing = findByCourseAndDraft(course, draftId).or(() -> findKey(course, key)).orElse(null);
    if (existing != null) {
      return existing;
    }
    UUID id = UUID.randomUUID();
    int inserted = jdbc.update(INSERT_INTO
        + " llm.calibration_runs(id,course_id,rubric_version_id,golden_set_version_id,model_deployment_id,"
        + "reason,created_by_user_id,idempotency_key,stage,calibration_draft_id,calibration_seed) select ?,?,?,?,?,"
        + "'MANUAL',?,?,'COURSE',?,? where exists(select 1 from llm.rubric_version_v2 v join"
        + " llm.rubric_families f on f.id=v.family_id where v.id=? and v.state='PUBLISHED' and f.scope='COURSE'"
        + " and f.deleted_at is null and f.course_id=?) and exists(select 1 from llm.golden_set_versions v join"
        + " llm.golden_set_families f on f.id=v.family_id where v.id=? and v.state='PUBLISHED'"
        + " and f.scope='COURSE' and f.course_id=?)",
        id, course, target.rubric(), target.golden(), target.deployment(), actor, key, draftId,
        (long) random.nextInt(Integer.MAX_VALUE), target.rubric(), course, target.golden(), course);
    if (inserted == 0) {
      throw CatalogCodes.calibrationConflict(
          CatalogCodes.CALIBRATION_RESOURCE_NOT_ELIGIBLE,
          Map.of("courseId", course, "draftId", draftId));
    }
    return byId(id).orElseThrow();
  }

  /** Registra la corrida de un borrador de desafío como propia, ligada a su borrador.
   * @param runId corrida
   * @param course curso
   * @param challenge desafío
   * @param draftId borrador
   * @param actor docente */
  public void registerChallengeRun(UUID runId, UUID course, UUID challenge, UUID draftId, UUID actor) {
    jdbc.update("update llm.calibration_runs set effective_scope='CHALLENGE' where id=?", runId);
    jdbc.update("insert into llm.challenge_subcalibration_runs (course_id,challenge_id,draft_id,"
        + "calibration_run_id,created_by_user_id) values (?,?,?,?,?) on conflict do nothing",
        course, challenge, draftId, runId, actor);
  }

  /** {@inheritDoc} */
  @Override
  public boolean isChallengeRun(UUID courseId, UUID runId) {
    return Boolean.TRUE.equals(jdbc.queryForObject(
        "select exists(select 1 from llm.calibration_runs where id=? and course_id=?"
            + " and effective_scope='CHALLENGE')", Boolean.class, runId, courseId));
  }

  /** {@inheritDoc} */
  @Override
  public Optional<ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunTargets> findTargets(
      UUID courseId, UUID runId) {
    return find(courseId, runId).map(run ->
        new ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunTargets(
            run.rubricVersionId(), run.goldenSetVersionId()));
  }

  /** {@inheritDoc} */
  @Override
  public Optional<UUID> createdBy(UUID courseId, UUID runId) {
    return jdbc.query("select created_by_user_id from llm.calibration_runs where id=? and course_id=?",
        (rs, row) -> rs.getObject(1, UUID.class), runId, courseId).stream().findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public Optional<UUID> deployment(UUID courseId, UUID runId) {
    return find(courseId, runId).map(run -> run.targets().modelDeploymentId());
  }

  /** {@inheritDoc} */
  @Override
  public boolean hasPassedBaseCalibration(UUID deploymentId) {
    return Boolean.TRUE.equals(jdbc.queryForObject(
        "select exists(select 1 from llm.calibration_runs where stage='PLATFORM' and course_id is null"
            + " and model_deployment_id=? and state='PASSED')",
        Boolean.class, deploymentId));
  }

  /** {@inheritDoc} */
  @Override
  public void markTeacherFunded(UUID runId, UUID owner, String termsVersion) {
    jdbc.update("update llm.calibration_runs set funding='TEACHER_KEY',personal_owner_user_id=?,"
        + "personal_terms_version=? where id=? and funding='ORGANIZATION'", owner, termsVersion, runId);
  }

  /** {@inheritDoc} */
  @Override
  public Optional<TeacherFunding> teacherFunding(UUID runId) {
    return jdbc.query("select personal_owner_user_id,personal_terms_version,model_deployment_id from llm.calibration_runs"
        + " where id=? and funding='TEACHER_KEY'",
        (rs, row) -> new TeacherFunding(rs.getObject("personal_owner_user_id", UUID.class),
            rs.getString("personal_terms_version"), rs.getObject("model_deployment_id", UUID.class)), runId)
        .stream().findFirst();
  }

  /** @param course owning course
   * @param target rubric, golden set and deployment
   * @param key idempotency key
   * @param actor enqueuing user
   * @param seed portable 32-bit seed of the run
   * @return the run created with that key, o la existente */
  public Run createCourseRun(UUID course, CalibrationTarget target, UUID key, UUID actor, long seed) {
    Run existing = findKey(course, key).orElse(null);
    if (existing != null) {
      return existing;
    }
    UUID id = UUID.randomUUID();
    int n = jdbc.update(
        INSERT_INTO
            + " llm.calibration_runs(id,course_id,rubric_version_id,golden_set_version_id,model_deployment_id,reason,"
            + "created_by_user_id,idempotency_key,stage,calibration_seed) select ?,?,?,?,?, 'MANUAL',?,?,'COURSE',?"
            + " where exists(select 1 from llm.rubric_version_v2 v join llm.rubric_families f on f.id=v.family_id"
            + " where v.id=? and v.state='PUBLISHED' and f.scope='COURSE' and f.deleted_at is null and f.course_id=?)"
            + " and exists(select 1 from llm.golden_set_versions v join llm.golden_set_families f on f.id=v.family_id"
            + " where v.id=? and v.state='PUBLISHED' and f.scope='COURSE' and f.course_id=?)",
        id, course, target.rubric(), target.golden(), target.deployment(), actor, key, seed,
        target.rubric(), course, target.golden(), course);
    if (n == 0) {
      throw new CalibrationConflictException(
          "CALIBRATION_VERSIONS_NOT_PUBLISHED", "Las versiones publicadas no pertenecen al curso");
    }
    return byId(id).orElseThrow();
  }

  /** @param organization organización que calibra
   * @param key clave de idempotencia
   * @return la corrida institucional creada con esa clave, si hay */
  public Optional<Run> findPlatformByKey(UUID organization, UUID key) {
    return jdbc.query(base() + " where r.stage='PLATFORM' and r.course_id is null and r.idempotency_key=?"
        + " and " + RUN_ORGANIZATION + "=?",
        (rs, row) -> row(rs), key, organization).stream().findFirst();
  }

  /** Compatibilidad: sin key de idempotencia (callers previos).
   * @param target rúbrica, golden set y modelo candidato institucionales.
   * @param actor usuario que encola la corrida.
   * @return la corrida creada. */
  public Run createPlatform(CalibrationTarget target, UUID actor) {
    return createPlatform(target, null, actor);
  }

  /** @param target rúbrica, golden set y modelo candidato institucionales.
   * @param key clave de idempotencia, o {@code null}.
   * @param actor usuario que encola la corrida.
   * @return la corrida creada o la ya existente con esa clave.
   * @throws CodedException si no son institucionales publicados (409) */
  public Run createPlatform(CalibrationTarget target, UUID key, UUID actor) {
    return createPlatform(target, key, null, actor);
  }

  /** @param organization organización que calibra
   * @param key clave de idempotencia
   * @return la huella del pedido que creó la corrida institucional con
   *     esa clave; vacía si no hay corrida o es anterior a la huella */
  public Optional<String> platformRequestHash(UUID organization, UUID key) {
    return jdbc.query("select r.request_hash from llm.calibration_runs r where r.stage='PLATFORM'"
        + " and r.course_id is null and r.idempotency_key=? and r.request_hash is not null"
        + " and " + RUN_ORGANIZATION + "=?",
        (rs, row) -> rs.getString(1), key, organization).stream().findFirst();
  }

  /** @param target rúbrica, golden set y modelo candidato institucionales.
   * @param key clave de idempotencia, o {@code null}.
   * @param requestHash huella del pedido, o {@code null}.
   * @param actor usuario que encola la corrida.
   * @return la corrida creada o la ya existente con esa clave.
   * @throws CodedException si no son institucionales publicados (409) */
  public Run createPlatform(CalibrationTarget target, UUID key, String requestHash, UUID actor) {
    if (key != null) {
      Run existing =
          jdbc
              .query(
                  base()
                      + " where r.stage='PLATFORM' and r.course_id is null and r.idempotency_key=?"
                      + " and " + RUN_ORGANIZATION + "=?",
                  (rs, row) -> row(rs),
                  key,
                  organizations.organizationFilter())
              .stream()
              .findFirst()
              .orElse(null);
      if (existing != null) {
        return existing;
      }
    }
    UUID id = UUID.randomUUID();
    int n =
        jdbc.update(
            INSERT_INTO
                + " llm.calibration_runs(id,rubric_version_id,golden_set_version_id,model_deployment_id,"
                + "reason,created_by_user_id,idempotency_key,request_hash,stage,organization_id) select"
                + " ?,?,?,?,'MANUAL',?,?,?,'PLATFORM',o.id from (select cast(? as uuid) as id) o"
                + " where exists(select 1 from"
                + " llm.rubric_version_v2 v join llm.rubric_families f on f.id=v.family_id where"
                + " v.id=? and v.state='PUBLISHED' and f.scope='PLATFORM'"
                + " and (f.organization_id=o.id or f.organization_id is null)) and exists(select 1 from"
                + " llm.golden_set_versions v join llm.golden_set_families f on f.id=v.family_id"
                + " where v.id=? and v.state='PUBLISHED' and f.scope='PLATFORM' and f.organization_id=o.id)",
            id,
            target.rubric(),
            target.golden(),
            target.deployment(),
            actor,
            key,
            requestHash,
            organizations.organizationForWrite(),
            target.rubric(),
            target.golden());
    if (n == 0) {
      throw new CodedException(
          CatalogCodes.LLM_INSTITUTIONAL_RESOURCES_NOT_PUBLISHED,
          "El perfil institucional requiere versiones PLATFORM publicadas");
    }
    return byId(id).orElseThrow();
  }

  /** Reclama la próxima corrida en cola, con {@code SELECT ... FOR UPDATE SKIP
   * LOCKED} para repartir el trabajo entre workers concurrentes sin bloquearse
   * entre ellos. Las corridas de un grupo van en orden: si la primera
   * reprueba, el resto se cancela sin gastar cupo.
   * @return la corrida reclamada (marcada como RUNNING), si había alguna */
  public Optional<Run> claimNextQueued() {
    return jdbc
        .query(
            "with next as (select id from llm.calibration_runs where state='QUEUED' order by"
                + " created_at for update skip locked limit 1) update llm.calibration_runs r set"
                + " state='RUNNING',started_at=now() from next where r.id=next.id returning"
                + " r.id,r.course_id,r.stage::text,r.state::text,r.progress,r.rubric_version_id,"
                + "r.golden_set_version_id,r.model_deployment_id,"
                + "r.mae_final,r.max_individual_error,r.reason,r.created_at,r.finished_at,"
                + "r.failure_code,r.failure_detail,r.expiration_reason,r.provider_fingerprint,"
                + "r.calibration_draft_id,r.parent_run_id",
            (rs, row) -> row(rs))
        .stream()
        .findFirst();
  }

  /** Claims the next queued calibration run for a worker.
   * @return claimed run identifier when a run is available */
  @Override
  public Optional<UUID> claimNextQueuedRunId() {
    return claimNextQueued().map(Run::id);
  }

  /** {@inheritDoc} */
  @Override
  public List<Orphan> findRunningStartedBefore(java.time.Instant startedBefore, int limit) {
    return jdbc.query("select id, course_id from llm.calibration_runs where state='RUNNING' and started_at < ?"
        + " order by started_at limit ?",
        (rs, row) -> new Orphan(rs.getObject("id", UUID.class), rs.getObject("course_id", UUID.class)),
        java.sql.Timestamp.from(startedBefore), limit);
  }

  /** {@inheritDoc} */
  @Override
  public Optional<UUID> organizationOfRun(UUID runId) {
    return jdbc.queryForList("select coalesce(r.organization_id, c.organization_id) from llm.calibration_runs r"
        + " left join llm.model_deployments d on d.id=r.model_deployment_id"
        + " left join llm.provider_credentials c on c.id=d.credential_id where r.id=?", UUID.class, runId)
        .stream().filter(java.util.Objects::nonNull).findFirst();
  }

  /** Busca una corrida de un curso por id.
   * @param course curso propietario de la corrida.
   * @param id corrida a buscar.
   * @return la corrida si existe y es del curso. */
  public Optional<Run> find(UUID course, UUID id) {
    return jdbc
        .query(base() + " where r.course_id=? and r.id=?", (rs, row) -> row(rs), course, id)
        .stream()
        .findFirst();
  }

  /** Projects only the fields required by historical calibration reactivation.
   * @param course course scope
   * @param id run identifier
   * @return historical run facts, if the run belongs to the course */
  public Optional<HistoricalCalibrationPort.HistoricalRun> findHistoricalRun(UUID course, UUID id) {
    return find(course, id).map(run -> new HistoricalCalibrationPort.HistoricalRun(
        run.id(), run.courseId(), run.state(), run.modelDeploymentId(), run.providerFingerprint()));
  }

  /** Returns the run linked to the course scoped draft, if present.
   * @param course course/cohort scope
   * @param draftId private draft identifier
   * @return linked run
   */
  public Optional<Run> findByCourseAndDraft(UUID course, UUID draftId) {
    return jdbc.query(base() + " where r.course_id=? and r.calibration_draft_id=?"
        + " order by r.created_at",
        (rs, row) -> row(rs), course, draftId).stream().findFirst();
  }

  /** Busca una corrida por id, sin restricción de curso.
   * @param id corrida a buscar.
   * @return la corrida si existe. */
  public Optional<Run> byId(UUID id) {
    return jdbc.query(base() + " where r.id=?", (rs, row) -> row(rs), id).stream().findFirst();
  }

  /** Busca una corrida institucional de una organización: la de otra
   * organización no se encuentra, igual que la inexistente.
   * @param organization organización que calibra
   * @param id identificador de la corrida
   * @return la corrida, si es institucional y de esa organización */
  public Optional<Run> platformById(UUID organization, UUID id) {
    return jdbc.query(base() + " where r.id=? and r.stage='PLATFORM' and " + RUN_ORGANIZATION + "=?",
        (rs, row) -> row(rs), id, organization).stream().findFirst();
  }

  /**
   * Finds runs for a course and maps them to history summaries.
   * @param courseId curso a consultar.
   * @return el resumen de las corridas del curso.
   */
  @Override
  public List<ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDraftPort.CalibrationRunSummary>
      findByCourse(UUID courseId) {
    return list(courseId).stream().map(CalibrationRunRepository::summary).toList();
  }

  /** Reads a course run window directly from PostgreSQL.
   * @param courseId course scope
   * @param limit maximum result count
   * @param offset zero-based result offset
   * @return ordered run summaries */
  @Override
  public List<ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDraftPort.CalibrationRunSummary>
      findByCourse(UUID courseId, int limit, long offset) {
    return jdbc.query(base() + " where r.course_id=? order by r.created_at desc limit ? offset ?",
        (rs, row) -> summary(row(rs)), courseId, limit, offset);
  }

  /** Counts all runs in a course.
   * @param courseId course scope
   * @return total run count */
  @Override
  public long countByCourse(UUID courseId) {
    Long count = jdbc.queryForObject("select count(*) from llm.calibration_runs where course_id=?",
        Long.class, courseId);
    return count == null ? 0 : count;
  }

  /**
   * Finds one course run and maps it to a history summary.
   * @param courseId curso propietario de la corrida.
   * @param runId corrida a consultar.
   * @return el resumen si la corrida existe en el curso.
   */
  @Override
  public Optional<ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDraftPort.CalibrationRunSummary>
      findByCourseAndRun(UUID courseId, UUID runId) {
    return find(courseId, runId).map(CalibrationRunRepository::summary);
  }

  /** {@inheritDoc} */
  @Override
  public List<DeploymentResult> lastResultsByDeployment(UUID courseId) {
    return jdbc.query(
        "select distinct on (model_deployment_id) model_deployment_id,state::text state,mae_final,"
            + "max_individual_error,failure_code from llm.calibration_runs where course_id=?"
            + " and state in ('PASSED','FAILED') order by model_deployment_id,created_at desc",
        (rs, row) -> new DeploymentResult(rs.getObject("model_deployment_id", UUID.class), rs.getString("state"),
            rs.getBigDecimal("mae_final"), rs.getObject("max_individual_error", Integer.class),
            rs.getString("failure_code")),
        courseId);
  }

  private static ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDraftPort.CalibrationRunSummary
      summary(Run run) {
    return new ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDraftPort.CalibrationRunSummary(
        run.id(), run.state(), run.stage(), run.rubricVersionId(), run.goldenSetVersionId(),
        run.modelDeploymentId(), run.progress(), run.maeFinal(), run.maxIndividualError(), run.failureCode(),
        run.createdAt(), run.finishedAt());
  }

  /**
   * Lists a course's runs from newest to oldest.
   * @param course curso a consultar.
   * @return las corridas del curso, más recientes primero.
   */
  public List<Run> list(UUID course) {
    return jdbc.query(
        base() + " where r.course_id=? order by r.created_at desc", (rs, row) -> row(rs), course);
  }

  /** Lista las corridas de calibración institucional de una organización.
   * @param organization organización que calibra.
   * @return las corridas institucionales, más recientes primero. */
  public List<Run> listPlatform(UUID organization) {
    return jdbc.query(
        base() + " where r.stage='PLATFORM' and " + RUN_ORGANIZATION + "=? order by r.created_at desc",
        (rs, row) -> row(rs), organization);
  }

  /** Lista una página de corridas institucionales, más recientes primero.
   * @param organization organización que calibra.
   * @param limit cantidad máxima de corridas.
   * @param offset corridas a saltear.
   * @return la página pedida, con orden estable por fecha e id. */
  public List<Run> listPlatform(UUID organization, int limit, long offset) {
    return jdbc.query(
        base() + " where r.stage='PLATFORM' and " + RUN_ORGANIZATION + "=?"
            + " order by r.created_at desc, r.id desc limit ? offset ?",
        (rs, row) -> row(rs),
        organization,
        limit,
        offset);
  }

  /** Cuenta las corridas de calibración institucional de una organización.
   * @param organization organización que calibra.
   * @return total de corridas institucionales. */
  public long countPlatform(UUID organization) {
    Long total =
        jdbc.queryForObject(
            "select count(*) from llm.calibration_runs r where r.stage='PLATFORM' and "
                + RUN_ORGANIZATION + "=?", Long.class, organization);
    return total == null ? 0 : total;
  }

  /** Promedio de error por dimensión de una corrida (claves del JSON en
   * mayúscula o minúscula).
   * @param runId corrida a consultar.
   * @return error promedio por dimensión; vacío si no hay casos evaluados */
  public Map<Dimension, BigDecimal> dimensionErrors(UUID runId) {
    var rows =
        jdbc.query(
            "select dimension_errors::text from llm.calibration_case_results where"
                + " calibration_run_id=? order by golden_set_case_id",
            (rs, row) -> parse(rs.getString("dimension_errors")),
            runId);
    if (rows.isEmpty()) {
      return Map.of();
    }
    Map<Dimension, BigDecimal> totals = new EnumMap<>(Dimension.class);
    for (var d : Dimension.values()) {
      totals.put(d, BigDecimal.ZERO);
    }
    for (var node : rows) {
      for (var d : Dimension.values()) {
        JsonNode value = node.get(d.name());
        if (value == null) {
          value = node.get(d.name().toLowerCase(Locale.ROOT));
        }
        totals.put(d, totals.get(d).add(BigDecimal.valueOf(value == null ? 0 : value.asInt())));
      }
    }
    BigDecimal count = BigDecimal.valueOf(rows.size());
    Map<Dimension, BigDecimal> averages = new EnumMap<>(Dimension.class);
    for (var d : Dimension.values()) {
      averages.put(
          d, totals.get(d).divide(count, DIMENSION_ERROR_SCALE, java.math.RoundingMode.HALF_UP));
    }
    return Map.copyOf(averages);
  }

  /** Obtiene el perfil de calibración institucional de una organización.
   * @param organization organización dueña del perfil.
   * @return el perfil configurado, si existe. */
  public Optional<Profile> profile(UUID organization) {
    return jdbc
        .query(
            "select golden_set_version_id,rubric_version_id,configured_at from"
                + " llm.institutional_calibration_profiles where organization_id=?",
            (rs, row) ->
                new Profile(
                    rs.getObject("golden_set_version_id", UUID.class),
                    rs.getObject(RUBRIC_VERSION_ID, UUID.class),
                    rs.getTimestamp("configured_at").toInstant()),
            organization)
        .stream()
        .findFirst();
  }

  /** Plantilla del perfil, con la fila bloqueada hasta el fin de la
   * transacción.
   * @param organization organización dueña del perfil.
   * @return la plantilla del perfil, si existe. */
  public Optional<UUID> lockedProfileRubric(UUID organization) {
    return jdbc.query("select rubric_version_id from llm.institutional_calibration_profiles"
        + " where organization_id=? for share",
        (rs, row) -> rs.getObject(RUBRIC_VERSION_ID, UUID.class), organization).stream().findFirst();
  }

  /** Configura el perfil institucional con versiones publicadas.
   * @param organization organización dueña del perfil
   * @param golden versión de golden set a usar
   * @param rubric versión de rúbrica a usar
   * @param actor usuario que lo configura
   * @throws CodedException si alguna versión no es institucional (409) */
  public void profile(UUID organization, UUID golden, UUID rubric, UUID actor) {
    Integer valid =
        jdbc.queryForObject(
            "select (exists(select 1 from llm.golden_set_versions v join llm.golden_set_families f"
                + " on f.id=v.family_id where v.id=? and v.state='PUBLISHED' and"
                + " f.scope='PLATFORM' and f.organization_id=?) and exists(select 1 from llm.rubric_version_v2 v"
                + " join llm.rubric_families f on f.id=v.family_id where v.id=? and v.state='PUBLISHED'"
                + " and f.scope='PLATFORM' and (f.organization_id=? or f.organization_id is null)))::int",
            Integer.class,
            golden,
            organization,
            rubric,
            organization);
    if (valid == null || valid != 1) {
      throw new CodedException(
          CatalogCodes.LLM_INSTITUTIONAL_RESOURCES_NOT_PUBLISHED,
          "El perfil requiere Golden Set y rúbrica institucionales publicados");
    }
    jdbc.update(
        INSERT_INTO
            + " llm.institutional_calibration_profiles(organization_id,golden_set_version_id,rubric_version_id,"
            + "configured_by_user_id) values(?,?,?,?) on conflict(organization_id) do update set"
            + " golden_set_version_id=excluded.golden_set_version_id,rubric_version_id=excluded.rubric_version_id,"
            + "configured_by_user_id=excluded.configured_by_user_id,configured_at=now()",
        organization,
        golden,
        rubric,
        actor);
  }

  /** Arma todo lo necesario para ejecutar una corrida en RUNNING: el modelo
   * candidato con su credencial activa, la rúbrica efectiva (estándar o
   * modular) y los casos del golden set.
   * @param id corrida a ejecutar.
   * @return la información de ejecución de la corrida.
   * @throws IllegalStateException si la corrida no está RUNNING */
  public Execution execution(UUID id) {
    Run run =
        byId(id)
            .filter(x -> "RUNNING".equals(x.state()))
            .orElseThrow(() -> new IllegalStateException("La corrida no está disponible"));
    Deployment deployment =
        jdbc
            .query(
                "select d.id,d.credential_id,c.provider_key,d.model_id from llm.model_deployments d"
                    + " join llm.provider_credentials c on c.id=d.credential_id where d.id=? and"
                    + " c.state='ACTIVE'",
                (rs, row) ->
                    new Deployment(
                        rs.getObject("id", UUID.class),
                        rs.getObject("credential_id", UUID.class),
                        rs.getString("provider_key"),
                        rs.getString("model_id")),
                run.modelDeploymentId())
            .stream()
            .findFirst()
            .orElseThrow(
                () -> new IllegalStateException("El candidato no tiene credencial activa"));
    // Las instrucciones del evaluador son el prompt detallado que aprobó el
    // docente
    // (V172) o, si no aprobó ninguno, su prompt crudo.
    var rubricMeta =
        jdbc
            .query(
                "select rubric_kind, coalesce(detailed_prompt, user_prompt) as user_prompt"
                    + " from llm.rubric_version_v2 where id=?",
                (rs, row) ->
                    new RubricMeta(
                        rs.getString("rubric_kind") != null
                            ? rs.getString("rubric_kind")
                            : "DEFAULT_INSTITUTIONAL",
                        rs.getString("user_prompt") != null ? rs.getString("user_prompt") : ""),
                run.rubricVersionId())
            .stream()
            .findFirst()
            .orElse(new RubricMeta("DEFAULT_INSTITUTIONAL", ""));
    String rubricKind = rubricMeta.kind();
    String userPrompt = rubricMeta.prompt();
    Map<Dimension, Integer> weights = new EnumMap<>(Dimension.class);
    Map<String, BigDecimal> dynamicWeights = new java.util.LinkedHashMap<>();
    List<String> dimensionKeys = new java.util.ArrayList<>();
    Map<String, List<Integer>> anchorScores = new java.util.LinkedHashMap<>();
    StringBuilder rubric = new StringBuilder(RUBRIC_TEXT_INITIAL_CAPACITY);
    if (MODULAR_CUSTOM.equalsIgnoreCase(rubricKind)) {
      jdbc.query(
          "select dimension_key,label,criterion,anchors::text,weight from"
              + " llm.rubric_custom_dimensions where rubric_version_id=? order by display_order,"
              + " dimension_key",
          rs -> {
            String key = rs.getString("dimension_key");
            String anchorsText = rs.getString("anchors");
            BigDecimal weight = rs.getBigDecimal(WEIGHT);
            dynamicWeights.put(key, weight);
            dimensionKeys.add(key);
            anchorScores.put(key, AnchorScores.of(json, anchorsText));
            rubric
                .append(key)
                .append(" (")
                .append(rs.getString("label"))
                .append(", peso ")
                .append(rs.getBigDecimal(WEIGHT))
                .append("): ")
                .append(rs.getString("criterion"))
                .append(anchorsClause(anchorsText))
                .append('\n');
          },
          run.rubricVersionId());
    } else {
      jdbc.query(
          "select dimension_key,label,criterion,anchors::text,weight from llm.rubric_dimension_v2"
              + " where rubric_version_id=? order by dimension_key",
          rs -> {
            var dimension = Dimension.valueOf(rs.getString("dimension_key"));
            String anchorsText = rs.getString("anchors");
            weights.put(dimension, rs.getBigDecimal(WEIGHT).intValueExact());
            dynamicWeights.put(dimension.name(), rs.getBigDecimal(WEIGHT));
            dimensionKeys.add(dimension.name());
            anchorScores.put(dimension.name(), AnchorScores.of(json, anchorsText));
            rubric
                .append(dimension)
                .append(" (peso ")
                .append(rs.getBigDecimal(WEIGHT))
                .append("): ")
                .append(rs.getString("criterion"))
                .append(anchorsClause(anchorsText))
                .append('\n');
          },
          run.rubricVersionId());
    }
    var cases =
        jdbc.query(
            "select id,transcript::text,challenge_context::text,reference_scores::text from"
                + " llm.golden_set_cases where golden_set_version_id=? order by case_order",
            (rs, row) -> {
              JsonNode refScoresNode = parse(rs.getString("reference_scores"));
              Map<String, Integer> dynScores = new java.util.LinkedHashMap<>();
              refScoresNode
                  .fieldNames()
                  .forEachRemaining(fn -> dynScores.put(fn, refScoresNode.path(fn).asInt(-1)));
              Map<Dimension, Integer> stdScores =
                  MODULAR_CUSTOM.equalsIgnoreCase(rubricKind) ? Map.of() : scores(refScoresNode);
              return new Case(
                  rs.getObject("id", UUID.class),
                  parse(rs.getString("transcript")),
                  parse(rs.getString("challenge_context")),
                  stdScores,
                  Map.copyOf(dynScores));
            },
            run.goldenSetVersionId());
    Long seed =
        jdbc
            .query(
                "select calibration_seed from llm.calibration_runs where id=?",
                (rs, row) -> rs.getObject("calibration_seed", Long.class),
                id)
            .stream()
            .filter(java.util.Objects::nonNull)
            .findFirst()
            .orElse(null);
    if (cases.isEmpty()) {
      throw new IllegalStateException("El Golden Set publicado no contiene casos");
    }
    return new Execution(
        new ExecutionSubject(run, deployment),
        new ExecutionRubric(
            rubric.toString(), rubricKind, userPrompt, List.copyOf(dimensionKeys)),
        new ExecutionScoring(Map.copyOf(weights), Map.copyOf(dynamicWeights), Map.copyOf(anchorScores)),
        new ExecutionSample(List.copyOf(cases), seed));
  }

  /** {@inheritDoc} */
  @Override
  public ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunExecution loadExecution(UUID id) {
    Execution execution = execution(id);
    Run run = execution.run();
    Deployment deployment = execution.deployment();
    return new ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunExecution(
        new ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunExecution.RunContext(
            new ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunExecution.CalibrationRun(
                run.id(), run.courseId(), run.stage()),
            new ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunExecution.CalibrationDeployment(
                deployment.id(), deployment.credentialId(), deployment.providerKey(), deployment.modelId())),
        new ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunExecution.Content(
            execution.rubric(), execution.rubricKind(), execution.userPrompt(), execution.dimensionKeys(),
            execution.cases().stream().map(item ->
                new ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunExecution.CalibrationCase(
                    item.id(), item.transcript(), item.challengeContext(), item.humanScores(),
                    item.dynamicHumanScores())).toList()),
        new ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunExecution.Scoring(
            execution.weights(), execution.dynamicWeights(), execution.scoring().anchorScores()),
        new ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunExecution.Inference(execution.seed()));
  }

  /** {@inheritDoc} */
  @Override
  public Optional<ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunExecution.EffectiveProfile>
      loadEffectiveProfile(UUID runId) {
    return effectiveProfile(runId).map(profile ->
        new ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunExecution.EffectiveProfile(
            profile.profileHash(), profile.canonicalContent()));
  }

  /** {@inheritDoc} */
  @Override
  public void saveCase(UUID runId,
      ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunExecution.CalibrationCase item,
      Map<Dimension, Integer> scores, Map<Dimension, Integer> weights) {
    saveCase(runId, new Case(item.id(), item.transcript(), item.challengeContext(),
        item.humanScores(), item.dynamicHumanScores()), scores, weights, null);
  }

  /** {@inheritDoc} */
  @Override
  public void saveCase(UUID runId,
      ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunExecution.CalibrationCase item,
      Map<Dimension, Integer> scores, Map<Dimension, Integer> weights,
      List<Map<String, Integer>> repetitions) {
    saveCase(runId, new Case(item.id(), item.transcript(), item.challengeContext(),
        item.humanScores(), item.dynamicHumanScores()), scores, weights, repetitions);
  }

  /** {@inheritDoc} */
  @Override
  public void saveCaseModular(UUID runId,
      ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunExecution.CalibrationCase item,
      Map<String, Integer> scores, Map<String, BigDecimal> weights) {
    saveCaseModular(runId, new Case(item.id(), item.transcript(), item.challengeContext(),
        item.humanScores(), item.dynamicHumanScores()), scores, weights, null);
  }

  /** {@inheritDoc} */
  @Override
  public void saveCaseModular(UUID runId,
      ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunExecution.CalibrationCase item,
      Map<String, Integer> scores, Map<String, BigDecimal> weights,
      List<Map<String, Integer>> repetitions) {
    saveCaseModular(runId, new Case(item.id(), item.transcript(), item.challengeContext(),
        item.humanScores(), item.dynamicHumanScores()), scores, weights, repetitions);
  }

  /** {@inheritDoc} */
  @Override
  public Map<UUID, ReusedCase>
      loadReusedCases(UUID runId) {
    List<ReusableRow> rows = jdbc.query(
        """
select gd.id as derived_case_id, r.model_scores::text as model_scores,
  r.repetition_scores::text as repetition_scores, (r.output_artifact->'team')::text as team
from llm.calibration_runs d
join llm.calibration_runs p on p.id = d.parent_run_id
join llm.golden_set_cases gd on gd.golden_set_version_id = d.golden_set_version_id
join llm.golden_set_cases gp on gp.golden_set_version_id = p.golden_set_version_id and gp.case_order = gd.case_order
join llm.calibration_case_results r on r.calibration_run_id = p.id and r.golden_set_case_id = gp.id
where d.id = ? and (d.rerun_case_orders is null or not (gd.case_order = any(d.rerun_case_orders)))
""",
        (rs, row) -> new ReusableRow(rs.getObject("derived_case_id", UUID.class),
            rs.getString("model_scores"), rs.getString("repetition_scores"), rs.getString("team")),
        runId);
    Map<UUID, ReusedCase> reused =
        new java.util.LinkedHashMap<>();
    for (ReusableRow row : rows) {
      reused.put(row.caseId(), reusedCase(row));
    }
    return Map.copyOf(reused);
  }

  private ReusedCase reusedCase(
      ReusableRow row) {
    return new ReusedCase(readScores(row.modelScores()), readRepetitions(row.repetitionScores()), row.team());
  }

  /** {@inheritDoc} */
  @Override
  public void saveTeamEvidence(UUID runId, UUID caseId, String teamJson) {
    jdbc.update("update llm.calibration_case_results set output_artifact = output_artifact"
        + " || jsonb_build_object('team', cast(? as jsonb))"
        + " where calibration_run_id = ? and golden_set_case_id = ?", teamJson, runId, caseId);
  }

  /** {@inheritDoc} */
  @Override
  public void saveTeamPrompts(UUID runId, UUID caseId, TeamPrompts prompts, boolean firstCase) {
    ObjectNode entry = new ObjectMapper().createObjectNode()
        .put("abPromptSha256", prompts.abSha256()).put("abPrompt", prompts.abText());
    if (prompts.arbiterSha256() != null) {
      entry.put("arbiterPromptSha256", prompts.arbiterSha256()).put("arbiterPrompt", prompts.arbiterText());
    }
    String content = new ObjectMapper().createObjectNode().set(caseId.toString(), entry).toString();
    // Un artefacto por corrida con una entrada por caso; el upsert lo completa de
    // forma atómica aunque los casos terminen a la vez.
    jdbc.update("insert into llm.calibration_run_artifacts(calibration_run_id, artifact_type, content,"
        + " content_sha256) values (?, 'TEAM_PROMPTS', cast(? as jsonb),"
        + " encode(sha256(convert_to(cast(? as jsonb)::text, 'UTF8')), 'hex'))"
        + " on conflict (calibration_run_id, artifact_type) do update set"
        + " content = llm.calibration_run_artifacts.content || excluded.content,"
        + " content_sha256 = encode(sha256(convert_to("
        + "(llm.calibration_run_artifacts.content || excluded.content)::text, 'UTF8')), 'hex')",
        runId, content, content);
    if (firstCase) {
      jdbc.update("update llm.calibration_runs set effective_prompt = ? where id = ?", prompts.abText(), runId);
    }
  }

  /** Fila reutilizable de una corrida original.
   * @param caseId caso de la corrida derivada
   * @param modelScores medianas guardadas, en JSON
   * @param repetitionScores repeticiones guardadas, en JSON o nulo
   * @param team lectura del equipo guardada con el caso, en JSON o nulo */
  private record ReusableRow(UUID caseId, String modelScores, String repetitionScores, String team) { }

  /** Tipo de rúbrica de una versión y las instrucciones del evaluador.
   * @param kind tipo de rúbrica (institucional por defecto o modular)
   * @param prompt prompt detallado aprobado o, si no, el prompt crudo */
  private record RubricMeta(String kind, String prompt) { }

  private Map<String, Integer> readScores(String value) {
    Map<String, Integer> scores = new java.util.LinkedHashMap<>();
    JsonNode node = parse(value);
    node.fieldNames().forEachRemaining(name -> scores.put(name, node.get(name).asInt()));
    return scores;
  }

  private List<Map<String, Integer>> readRepetitions(String value) {
    List<Map<String, Integer>> repetitions = new java.util.ArrayList<>();
    if (value != null) {
      parse(value).forEach(node -> repetitions.add(readScores(node.toString())));
    }
    return value == null ? null : repetitions;
  }

  /** Guarda el resultado de evaluar un caso (rúbrica estándar).
   * @param run corrida a la que pertenece el resultado.
   * @param c caso evaluado.
   * @param model puntajes asignados por el modelo, por dimensión.
   * @param weights pesos de cada dimensión.
   * @param repetitions repeticiones válidas, o nulo si no se guardan. */
  public void saveCase(
      UUID run, Case c, Map<Dimension, Integer> model, Map<Dimension, Integer> weights,
      List<Map<String, Integer>> repetitions) {
    BigDecimal human = finalScore(c.humanScores(), weights);
    BigDecimal calculated = finalScore(model, weights);
    Map<Dimension, Integer> errors = new EnumMap<>(Dimension.class);
    for (var d : Dimension.values()) {
      errors.put(d, Math.abs(c.humanScores().get(d) - model.get(d)));
    }
    jdbc.update(
        INSERT_INTO
            + " llm.calibration_case_results(calibration_run_id,golden_set_case_id,model_scores,"
            + "human_final_score,model_final_score,dimension_errors,final_error,output_artifact,"
            + "repetition_scores)"
            + " values(?,?,cast(? as jsonb),?,?,cast(? as jsonb),?,cast(? as jsonb),cast(? as jsonb)) on"
            + " conflict(calibration_run_id,golden_set_case_id) do nothing",
        run,
        c.id(),
        write(scoresNode(model)),
        human,
        calculated,
        write(scoresNode(errors)),
        human.subtract(calculated).abs(),
        write(scoresNode(model)),
        repetitionsJson(repetitions));
  }

  /** Guarda un caso sin repeticiones (corridas anteriores a V310).
   * @param run corrida a la que pertenece el resultado.
   * @param c caso evaluado.
   * @param model puntajes asignados por el modelo, por dimensión.
   * @param weights pesos de cada dimensión. */
  public void saveCase(
      UUID run, Case c, Map<Dimension, Integer> model, Map<Dimension, Integer> weights) {
    saveCase(run, c, model, weights, null);
  }

  /** Guarda un caso modular sin repeticiones (corridas previas a V310).
   * @param run corrida a la que pertenece el resultado.
   * @param c caso evaluado.
   * @param model puntajes asignados por el modelo, por clave de dimensión.
   * @param weights pesos de cada dimensión custom. */
  public void saveCaseModular(
      UUID run, Case c, Map<String, Integer> model, Map<String, BigDecimal> weights) {
    saveCaseModular(run, c, model, weights, null);
  }

  /** Serializa las repeticiones de un caso como arreglo JSON.
   * @param repetitions repeticiones por clave, o nulo
   * @return el arreglo en JSON, o nulo si no hay repeticiones que guardar */
  private String repetitionsJson(List<Map<String, Integer>> repetitions) {
    if (repetitions == null) {
      return null;
    }
    var array = json.createArrayNode();
    for (Map<String, Integer> repetition : repetitions) {
      var node = json.createObjectNode();
      repetition.forEach(node::put);
      array.add(node);
    }
    return write(array);
  }

  /** @param run corrida a la que pertenece el resultado.
   * @param c caso evaluado.
   * @param model puntajes asignados por el modelo, por clave de dimensión
   * @param weights pesos de cada dimensión custom.
   * @param repetitions repeticiones válidas, o nulo si no se guardan.
   *     Guarda el caso (rúbrica modular custom) comparado con el humano. */
  public void saveCaseModular(
      UUID run, Case c, Map<String, Integer> model, Map<String, BigDecimal> weights,
      List<Map<String, Integer>> repetitions) {
    BigDecimal human = finalScoreModular(c.dynamicHumanScores(), weights);
    BigDecimal calculated = finalScoreModular(model, weights);
    Map<String, Integer> errors = new java.util.LinkedHashMap<>();
    for (var k : weights.keySet()) {
      int hVal = c.dynamicHumanScores().getOrDefault(k, 0);
      int mVal = model.getOrDefault(k, 0);
      errors.put(k, Math.abs(hVal - mVal));
    }
    var modelNode = json.createObjectNode();
    model.forEach(modelNode::put);
    var errorsNode = json.createObjectNode();
    errors.forEach(errorsNode::put);
    jdbc.update(
        INSERT_INTO
            + " llm.calibration_case_results(calibration_run_id,golden_set_case_id,model_scores,"
            + "human_final_score,model_final_score,dimension_errors,final_error,output_artifact,"
            + "repetition_scores)"
            + " values(?,?,cast(? as jsonb),?,?,cast(? as jsonb),?,cast(? as jsonb),cast(? as jsonb)) on"
            + " conflict(calibration_run_id,golden_set_case_id) do nothing",
        run,
        c.id(),
        write(modelNode),
        human,
        calculated,
        write(errorsNode),
        human.subtract(calculated).abs(),
        write(modelNode),
        repetitionsJson(repetitions));
  }

  /** Actualiza el porcentaje de avance de una corrida en ejecución.
   * @param id corrida a actualizar.
   * @param value porcentaje de avance. */
  @Override
  public void progress(UUID id, int value) {
    jdbc.update(
        "update llm.calibration_runs set progress=? where id=? and state='RUNNING'", value, id);
  }

  /** Registra la política de inferencia y el fingerprint del proveedor usados
   * la corrida, para su reproducibilidad.
   * @param id corrida a actualizar.
   * @param policy política de inferencia efectiva, en JSON.
   * @param fingerprint fingerprint reportado por el proveedor. */
  @Override
  public void recordInference(UUID id, String policy, String fingerprint) {
    jdbc.update(
        "update llm.calibration_runs set inference_policy=cast(? as jsonb),provider_fingerprint=?"
            + " where id=?",
        policy,
        fingerprint,
        id);
  }

  /** Cierra una corrida en ejecución con su resultado final.
   * @param id corrida a cerrar.
   * @param pass si la corrida pasó el umbral de aprobación.
   * @param mae error absoluto medio final.
   * @param max error individual máximo observado.
   * @return si la corrida seguía en ejecución y quedó cerrada. */
  @Override
  public boolean finish(UUID id, boolean pass, BigDecimal mae, int max) {
    boolean closed = jdbc.update(
        "update llm.calibration_runs set state=cast(? as"
            + " llm.calibration_state),progress=100,mae_final=?,max_individual_error=?,finished_at=now()"
            + " where id=? and state='RUNNING'",
        pass ? "PASSED" : "FAILED",
        mae,
        max,
        id) == 1;
    if (closed) {
      promoteLatestPassedInstitutionalRun();
    }
    return closed;
  }

  /** Deja como perfil institucional la última corrida aprobada, salvo que
   * haya otra más nueva en cola o en curso: esa decide cuando termine. Se
   * reevalúa cada vez que una corrida cierra, así una aprobada que esperaba
   * a otra más nueva se promueve si la más nueva falla o expira. Cada
   * organización tiene su perfil: la de la corrida o, si no la guardó, la de
   * su key (como {@link #organizationOfRun}). */
  private void promoteLatestPassedInstitutionalRun() {
    jdbc.update(
        "with p as (select r.golden_set_version_id,r.rubric_version_id,r.created_by_user_id,r.state,"
            + "r.created_at,coalesce(r.organization_id,c.organization_id) as org from llm.calibration_runs r"
            + " left join llm.model_deployments d on d.id=r.model_deployment_id"
            + " left join llm.provider_credentials c on c.id=d.credential_id"
            + " where r.stage='PLATFORM' and r.course_id is null)"
            + " insert into llm.institutional_calibration_profiles(organization_id,golden_set_version_id,"
            + "rubric_version_id,configured_by_user_id) select distinct on (r.org) r.org,"
            + "r.golden_set_version_id,r.rubric_version_id,r.created_by_user_id from p r"
            + " where r.state='PASSED' and r.org is not null and not exists(select 1 from p n"
            + " where n.org=r.org and n.created_at>r.created_at and n.state in ('QUEUED','RUNNING'))"
            + " order by r.org,r.created_at desc on conflict(organization_id) do update set"
            + " golden_set_version_id=excluded.golden_set_version_id,"
            + "rubric_version_id=excluded.rubric_version_id,"
            + "configured_by_user_id=excluded.configured_by_user_id,configured_at=now() where"
            + " (llm.institutional_calibration_profiles.golden_set_version_id,"
            + "llm.institutional_calibration_profiles.rubric_version_id) is distinct from"
            + " (excluded.golden_set_version_id,excluded.rubric_version_id)");
  }

  /** @param organization organización que calibra
   * @return la plantilla de la última corrida institucional, aprobada o no, si
   *     hay */
  public Optional<UUID> latestPlatformRunRubric(UUID organization) {
    return jdbc.query("select r.rubric_version_id from llm.calibration_runs r where r.stage='PLATFORM'"
        + " and r.course_id is null and " + RUN_ORGANIZATION + "=? order by r.created_at desc limit 1",
        (rs, row) -> rs.getObject(RUBRIC_VERSION_ID, UUID.class), organization).stream().findFirst();
  }

  /** Deja el veredicto de una corrida que terminó sin cumplir PAR-14.
   * @param id corrida ya marcada como fallida.
   * @param code código del veredicto.
   * @param detail explicación para el usuario. */
  @Override
  public void recordVerdict(UUID id, String code, String detail) {
    jdbc.update(
        "update llm.calibration_runs set failure_code=?,failure_detail=? where id=? and"
            + " state='FAILED'",
        code,
        detail,
        id);
  }

  /** Marca una corrida en ejecución como fallida.
   * @param id corrida a marcar.
   * @param code código de la falla.
   * @param detail detalle de la falla.
   * @return si la corrida seguía en ejecución y quedó fallida. */
  @Override
  public boolean fail(UUID id, String code, String detail) {
    boolean failed = jdbc.update(
        "update llm.calibration_runs set"
            + " state='FAILED',failure_code=?,failure_detail=?,finished_at=now() where id=? and"
            + " state='RUNNING'",
        code,
        detail,
        id) == 1;
    if (failed) {
      promoteLatestPassedInstitutionalRun();
    }
    return failed;
  }

  /** Marca una corrida como expirada.
   * @param id corrida a marcar.
   * @param reason motivo de la expiración. */
  @Override
  public void expire(UUID id, String reason) {
    jdbc.update(
        "update llm.calibration_runs set state='EXPIRED', expiration_reason=? where id=?",
        reason,
        id);
    promoteLatestPassedInstitutionalRun();
  }

  private String base() {
    return "select"
        + " r.id,r.course_id,r.stage::text,r.state::text,r.progress,r.rubric_version_id,"
        + "r.golden_set_version_id,r.model_deployment_id,"
        + "r.mae_final,r.max_individual_error,r.reason,r.created_at,r.finished_at,"
        + "r.failure_code,r.failure_detail,r.expiration_reason,r.provider_fingerprint,"
        + "r.calibration_draft_id,r.parent_run_id"
        + " from llm.calibration_runs r";
  }

  private Optional<Run> findKey(UUID course, UUID key) {
    return jdbc
        .query(
            base() + " where r.course_id=? and r.idempotency_key=?",
            (rs, row) -> row(rs),
            course,
            key)
        .stream()
        .findFirst();
  }

  private Run row(java.sql.ResultSet rs) throws java.sql.SQLException {
    return new Run(
        new RunIdentity(
            rs.getObject("id", UUID.class), rs.getObject("course_id", UUID.class), rs.getString("stage"),
            rs.getObject("calibration_draft_id", UUID.class), rs.getObject("parent_run_id", UUID.class)),
        new RunProgress(rs.getString("state"), rs.getInt("progress")),
        new RunTargets(
            rs.getObject(RUBRIC_VERSION_ID, UUID.class),
            rs.getObject("golden_set_version_id", UUID.class),
            rs.getObject("model_deployment_id", UUID.class)),
        new RunMetrics(
            rs.getBigDecimal("mae_final"), rs.getObject("max_individual_error", Integer.class)),
        new RunAudit(
            rs.getString("reason"),
            rs.getTimestamp("created_at").toInstant(),
            rs.getTimestamp(FINISHED_AT) == null ? null : rs.getTimestamp(FINISHED_AT).toInstant(),
            rs.getString("failure_code"),
            rs.getString("failure_detail"),
            rs.getString("expiration_reason")),
        rs.getString("provider_fingerprint"));
  }

  /** Las anclas de una dimensión sin niveles no van al prompt.
   * @param anchors anclas en JSON
   * @return la cláusula de anclas, o vacío si no tiene niveles */
  private String anchorsClause(String anchors) {
    try {
      JsonNode node = json.readTree(anchors);
      boolean leveled = node != null
          && (node.hasNonNull("low") || node.hasNonNull("medium") || node.hasNonNull("high"));
      return leveled ? " Anclas: " + anchors : "";
    } catch (com.fasterxml.jackson.core.JsonProcessingException failure) {
      return " Anclas: " + anchors;
    }
  }

  private JsonNode parse(String s) {
    try {
      return json.readTree(s);
    } catch (Exception e) {
      throw new IllegalStateException("Datos de calibración inválidos", e);
    }
  }

  private Map<Dimension, Integer> scores(JsonNode node) {
    Map<Dimension, Integer> result = new EnumMap<>(Dimension.class);
    for (var d : Dimension.values()) {
      result.put(d, node.path(d.name()).asInt(-1));
    }
    return Map.copyOf(result);
  }

  private BigDecimal finalScore(Map<Dimension, Integer> scores, Map<Dimension, Integer> weights) {
    BigDecimal result = BigDecimal.ZERO;
    for (var d : Dimension.values()) {
      result =
          result.add(
              BigDecimal.valueOf(scores.get(d))
                  .multiply(BigDecimal.valueOf(weights.get(d)))
                  .movePointLeft(2));
    }
    return result;
  }

  private BigDecimal finalScoreModular(Map<String, Integer> scores, Map<String, BigDecimal> weights) {
    BigDecimal result = BigDecimal.ZERO;
    if (weights == null) {
      return result;
    }
    for (String dimension : weights.keySet()) {
      int s = scores.getOrDefault(dimension, 0);
      result =
          result.add(
              BigDecimal.valueOf(s)
                  .multiply(weights.get(dimension))
                  .movePointLeft(2));
    }
    return result;
  }

  private JsonNode scoresNode(Map<Dimension, Integer> scores) {
    var node = json.createObjectNode();
    scores.forEach((d, v) -> node.put(d.name(), v));
    return node;
  }

  private String write(JsonNode n) {
    try {
      return json.writeValueAsString(n);
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  /** Identidad de una corrida.
   * @param id id de la corrida
   * @param courseId curso propietario, {@code null} si es institucional
   * @param stage "COURSE" o "PLATFORM"
   * @param draftId borrador de origen, o {@code null}
   * @param parentRunId corrida original de una corrección, o {@code null} */
  public record RunIdentity(UUID id, UUID courseId, String stage, UUID draftId, UUID parentRunId) {
    /** Identidad sin origen conocido (corrida manual no derivada).
     * @param idParam id de la corrida
     * @param courseIdParam curso propietario
     * @param stageParam etapa */
    public RunIdentity(UUID idParam, UUID courseIdParam, String stageParam) {
      this(idParam, courseIdParam, stageParam, null, null);
    }
  }

  /** @param state estado de la corrida
   * @param progress porcentaje de avance */
  public record RunProgress(String state, int progress) { }

  /** Qué se está calibrando en esta corrida.
   * @param rubricVersionId versión de rúbrica calibrada
   * @param goldenSetVersionId versión de golden set calibrada
   * @param modelDeploymentId modelo candidato calibrado */
  public record RunTargets(UUID rubricVersionId, UUID goldenSetVersionId, UUID modelDeploymentId) { }

  /** @param maeFinal error absoluto medio final, o {@code null} si no terminó
   * @param maxIndividualError error individual máximo, o {@code null} */
  public record RunMetrics(BigDecimal maeFinal, Integer maxIndividualError) { }

  /** @param reason motivo de la corrida
   * @param createdAt fecha de creación
   * @param finishedAt fecha de finalización, o {@code null} si sigue en curso
   * @param failureCode código de falla, o {@code null}
   * @param failureDetail detalle de la falla, o {@code null}
   * @param expirationReason motivo de expiración, o {@code null} */
  public record RunAudit(
      String reason,
      java.time.Instant createdAt,
      java.time.Instant finishedAt,
      String failureCode,
      String failureDetail,
      String expirationReason) { }

  /** @param identity id, curso propietario y etapa
   * @param runProgress estado y porcentaje de avance
   * @param targets rúbrica, golden set y modelo candidato calibrados
   * @param metrics error absoluto medio y error individual máximo
   * @param audit motivo, fechas y datos de falla/expiración
   * @param providerFingerprint fingerprint reportado durante la corrida */
  public record Run(
      @JsonUnwrapped RunIdentity identity,
      @JsonUnwrapped RunProgress runProgress,
      @JsonUnwrapped RunTargets targets,
      @JsonUnwrapped RunMetrics metrics,
      @JsonUnwrapped RunAudit audit,
      String providerFingerprint) {
    /** Constructor retenido para proyecciones ligeras y llamadas existentes.
     * @param identityParam identidad de la corrida
     * @param progressParam estado y avance de la corrida
     * @param targetsParam objetivos de calibración
     * @param metricsParam métricas finales
     * @param auditParam auditoría de la corrida */
    public Run(RunIdentity identityParam, RunProgress progressParam, RunTargets targetsParam,
        RunMetrics metricsParam, RunAudit auditParam) {
      this(identityParam, progressParam, targetsParam, metricsParam, auditParam, null);
    }
    /** Construye una corrida mínima, para casos de test/compatibilidad.
     * @param idParam id de la corrida.
     * @param stateParam estado de la corrida.
     * @param progressParam porcentaje de avance. */
    public Run(UUID idParam, String stateParam, int progressParam) {
      this(
          new RunIdentity(idParam, null, "COURSE"),
          new RunProgress(stateParam, progressParam),
          new RunTargets(null, null, null),
          new RunMetrics(null, null),
          new RunAudit("MANUAL", java.time.Instant.now(), null, null, null, null));
    }

    /** @return id de la corrida */
    public UUID id() {
      return identity.id();
    }

    /** @return curso propietario, o {@code null} si es institucional */
    public UUID courseId() {
      return identity.courseId();
    }

    /** @return "COURSE" o "PLATFORM" */
    public String stage() {
      return identity.stage();
    }

    /** @return estado de la corrida */
    public String state() {
      return runProgress.state();
    }

    /** @return porcentaje de avance */
    public int progress() {
      return runProgress.progress();
    }

    /** @return versión de rúbrica calibrada */
    public UUID rubricVersionId() {
      return targets.rubricVersionId();
    }

    /** @return versión de golden set calibrada */
    public UUID goldenSetVersionId() {
      return targets.goldenSetVersionId();
    }

    /** @return modelo candidato calibrado */
    public UUID modelDeploymentId() {
      return targets.modelDeploymentId();
    }

    /** @return error absoluto medio final, o {@code null} si no terminó */
    public BigDecimal maeFinal() {
      return metrics.maeFinal();
    }

    /** @return error individual máximo, o {@code null} */
    public Integer maxIndividualError() {
      return metrics.maxIndividualError();
    }

    /** @return motivo de la corrida */
    public String reason() {
      return audit.reason();
    }

    /** @return fecha de creación */
    public java.time.Instant createdAt() {
      return audit.createdAt();
    }

    /** @return fecha de finalización, o {@code null} si sigue en curso */
    public java.time.Instant finishedAt() {
      return audit.finishedAt();
    }

    /** @return código de falla, o {@code null} */
    public String failureCode() {
      return audit.failureCode();
    }

    /** @return detalle de la falla, o {@code null} */
    public String failureDetail() {
      return audit.failureDetail();
    }

    /** @return motivo de expiración, o {@code null} */
    public String expirationReason() {
      return audit.expirationReason();
    }
  }

  /** @param goldenSetVersionId versión de golden set institucional configurada.
   * @param rubricVersionId versión de rúbrica institucional configurada.
   * @param configuredAt fecha de configuración. */
  public record Profile(
      UUID goldenSetVersionId, UUID rubricVersionId, java.time.Instant configuredAt) { }

  /** @param id id del modelo desplegado.
   * @param credentialId credencial activa asociada.
   * @param providerKey clave del proveedor.
   * @param modelId id del modelo en el proveedor. */
  public record Deployment(UUID id, UUID credentialId, String providerKey, String modelId) { }

  /** @param id id del caso del golden set.
   * @param transcript transcripción del caso.
   * @param challengeContext contexto del desafío del caso.
   * @param humanScores puntajes de referencia humana, por dimensión estándar.
   * @param dynamicHumanScores puntajes de referencia humana, por clave */
  public record Case(
      UUID id,
      JsonNode transcript,
      JsonNode challengeContext,
      Map<Dimension, Integer> humanScores,
      Map<String, Integer> dynamicHumanScores) {
    /** Construye el caso sin puntajes modulares.
     * @param idParam id del caso.
     * @param transcriptParam transcripción del caso.
     * @param challengeContextParam contexto del desafío del caso.
     * @param humanScoresParam puntajes de referencia humana, por dimensión */
    public Case(
        UUID idParam,
        JsonNode transcriptParam,
        JsonNode challengeContextParam,
        Map<Dimension, Integer> humanScoresParam) {
      this(idParam, transcriptParam, challengeContextParam, humanScoresParam, Map.of());
    }
  }

  /** @param run corrida a ejecutar
   * @param deployment modelo candidato con su credencial activa */
  public record ExecutionSubject(Run run, Deployment deployment) { }

  /** Rúbrica efectiva de la ejecución.
   * @param rubric texto de la rúbrica efectiva, para el prompt del evaluador
   * @param rubricKind tipo de rúbrica (INSTITUTIONAL o MODULAR_CUSTOM)
   * @param userPrompt prompt de usuario de la rúbrica, o {@code null}
   * @param dimensionKeys claves de las dimensiones, en orden */
  public record ExecutionRubric(
      String rubric, String rubricKind, String userPrompt, List<String> dimensionKeys) { }

  /** @param weights pesos por dimensión estándar (vacío si es modular)
   * @param dynamicWeights pesos por clave de dimensión (estándar o modular)
   * @param anchorScores puntajes de ancla por dimensión, ascendentes */
  public record ExecutionScoring(Map<Dimension, Integer> weights, Map<String, BigDecimal> dynamicWeights,
      Map<String, List<Integer>> anchorScores) {
    /** Sin puntajes de ancla (la rúbrica no los aporta).
     * @param weightsParam pesos por dimensión estándar
     * @param dynamicParam pesos por clave de dimensión */
    public ExecutionScoring(Map<Dimension, Integer> weightsParam, Map<String, BigDecimal> dynamicParam) {
      this(weightsParam, dynamicParam, Map.of());
    }
  }

  /** @param cases casos del golden set a evaluar
   * @param seed semilla de calibración de la corrida, o {@code null} */
  public record ExecutionSample(List<Case> cases, Long seed) { }

  /** Ejecución de una corrida contra el proveedor: quién/qué se ejecuta,
   * con qué rúbrica, cómo se pondera y sobre qué muestra.
   * @param subject corrida y modelo candidato
   * @param rubricInfo rúbrica efectiva de la ejecución
   * @param scoring pesos por dimensión (estándar y/o modular)
   * @param sample casos del golden set y semilla */
  public record Execution(
      ExecutionSubject subject, ExecutionRubric rubricInfo, ExecutionScoring scoring, ExecutionSample sample) {
    /** @param runParam corrida a ejecutar.
     * @param deploymentParam modelo candidato con su credencial activa.
     * @param weightsParam pesos por dimensión estándar.
     * @param rubricParam texto de la rúbrica efectiva.
     * @param casesParam casos del golden set a evaluar.
     * @param seedParam semilla de calibración de la corrida, o {@code null}. */
    public Execution(
        Run runParam,
        Deployment deploymentParam,
        Map<Dimension, Integer> weightsParam,
        String rubricParam,
        List<Case> casesParam,
        Long seedParam) {
      this(
          new ExecutionSubject(runParam, deploymentParam),
          new ExecutionRubric(
              rubricParam,
              "DEFAULT_INSTITUTIONAL",
              null,
              List.of("AUTONOMY", "CLARITY", "PROGRESSION", "COMPLIANCE", "EFFICIENCY")),
          new ExecutionScoring(weightsParam, Map.of()),
          new ExecutionSample(casesParam, seedParam));
    }

    /** @return corrida a ejecutar */
    public Run run() {
      return subject.run();
    }

    /** @return modelo candidato con su credencial activa */
    public Deployment deployment() {
      return subject.deployment();
    }

    /** @return pesos por dimensión estándar (vacío si es modular) */
    public Map<Dimension, Integer> weights() {
      return scoring.weights();
    }

    /** @return texto de la rúbrica efectiva */
    public String rubric() {
      return rubricInfo.rubric();
    }

    /** @return casos del golden set a evaluar */
    public List<Case> cases() {
      return sample.cases();
    }

    /** @return semilla de calibración de la corrida, o {@code null} */
    public Long seed() {
      return sample.seed();
    }

    /** @return tipo de rúbrica (INSTITUTIONAL o MODULAR_CUSTOM) */
    public String rubricKind() {
      return rubricInfo.rubricKind();
    }

    /** @return prompt de usuario de la rúbrica, o {@code null} */
    public String userPrompt() {
      return rubricInfo.userPrompt();
    }

    /** @return claves de las dimensiones de la rúbrica, en orden */
    public List<String> dimensionKeys() {
      return rubricInfo.dimensionKeys();
    }

    /** @return pesos por clave de dimensión (estándar o modular) */
    public Map<String, BigDecimal> dynamicWeights() {
      return scoring.dynamicWeights();
    }

    /** @return curso propietario, o {@code null} si es institucional */
    public UUID courseId() {
      return run() != null ? run().courseId() : null;
    }
  }

  /** Devuelve la corrida como record de dominio; lo usan el runner de
   * evaluación, el módulo shadow y los tests de integración. {@link
   * #byId(UUID)} sigue devolviendo la fila cruda del adaptador.
   * @param id corrida a buscar.
   * @return la corrida en formato de dominio, si existe. */
  public Optional<ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationRun> findById(UUID id) {
    return byId(id).map(CalibrationRunRepository::toDomain);
  }

  private static ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationRun toDomain(Run r) {
    return new ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationRun(
        r.id(),
        r.state(),
        r.progress(),
        r.rubricVersionId(),
        r.goldenSetVersionId(),
        r.modelDeploymentId(),
        r.maeFinal() == null ? null : r.maeFinal().doubleValue(),
        r.maxIndividualError(),
        r.reason(),
        r.createdAt(),
        r.finishedAt());
  }

  /** Guarda progreso y métricas parciales de una corrida (usado por el runner
   * evaluación).
   * @param id corrida a actualizar.
   * @param progress porcentaje de avance.
   * @param maeFinal error absoluto medio parcial, o {@code null}.
   * @param maxIndividualError error individual máximo parcial, o null */
  public void recordProgress(UUID id, int progress, Double maeFinal, Integer maxIndividualError) {
    jdbc.update(
        "update llm.calibration_runs set progress=?, mae_final=?, max_individual_error=? where"
            + " id=?",
        progress,
        maeFinal == null ? null : BigDecimal.valueOf(maeFinal),
        maxIndividualError,
        id);
  }
}

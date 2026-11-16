package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDraftPort;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraft;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraftState;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraft.TargetType;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** JDBC persistence adapter for private calibration drafts. */
@Repository
public class CalibrationDraftRepository implements CalibrationDraftPort {
  /** Maximum draft page size accepted by the repository. */
  private static final int MAX_PAGE_SIZE = 100;
  /** Shared select clause for draft queries. */
  private static final String DRAFT_SELECT = "select draft_id, course_id, challenge_id, target_type, "
      + "created_by_user_id, revision, state, baseline::text, created_at, updated_at, consumed_at "
      + "from llm.calibration_drafts ";
  /** JDBC access for draft persistence. */
  private final JdbcTemplate jdbc;
  /** Trusted tenant boundary for details, pages and counts. */
  private final OrganizationScopeContext organizations;
  /** Same predicate in every administrative projection. */
  private static final String ORGANIZATION_FILTER =
      " and organization_id is not distinct from coalesce(?::uuid, organization_id)";

  /** @param jdbcParam database access
   * @param organizationsParam trusted tenant context */
  public CalibrationDraftRepository(JdbcTemplate jdbcParam, OrganizationScopeContext organizationsParam) {
    this.jdbc = jdbcParam;
    this.organizations = organizationsParam;
  }

  /** Borrador creado con esa clave en el curso, dentro del alcance del llamador. */
  @Override
  public Optional<UUID> findIdByCreationKey(UUID courseId, UUID idempotencyKey) {
    return jdbc.query("select draft_id from llm.calibration_drafts where course_id = ?"
            + " and creation_idempotency_key = ?" + ORGANIZATION_FILTER,
        (rs, rowNum) -> rs.getObject("draft_id", UUID.class), courseId, idempotencyKey,
        organizations.organizationFilter()).stream().findFirst();
  }

  /** Huella del cuerpo del pedido que creó el borrador con esa clave. */
  @Override
  public Optional<String> findCreationRequestHash(UUID courseId, UUID idempotencyKey) {
    return jdbc.query("select creation_request_hash from llm.calibration_drafts where course_id = ?"
            + " and creation_idempotency_key = ?" + ORGANIZATION_FILTER,
        (rs, rowNum) -> Optional.ofNullable(rs.getString("creation_request_hash")), courseId, idempotencyKey,
        organizations.organizationFilter()).stream().findFirst().flatMap(hash -> hash);
  }

  /** Une el borrador con la clave del pedido que lo creó y con la huella de su cuerpo. */
  @Override
  public void bindCreationKey(UUID draftId, UUID idempotencyKey, String requestHash) {
    jdbc.update("update llm.calibration_drafts set creation_idempotency_key = ?, creation_request_hash = ?"
        + " where draft_id = ?", idempotencyKey, requestHash, draftId);
  }

  /**
   * Finds a draft by its identifier.
   */
  @Override
  public Optional<CalibrationDraft> findById(UUID draftId) {
    return jdbc.query(DRAFT_SELECT + "where draft_id = ?" + ORGANIZATION_FILTER,
        CalibrationDraftRepository::mapDraft, draftId, organizations.organizationFilter())
        .stream().findFirst();
  }

  /**
   * Returns a page of drafts ordered by creation time.
   */
  @Override
  public List<CalibrationDraft> findPage(int offset, int limit) {
    if (offset < 0 || limit < 1 || limit > MAX_PAGE_SIZE) {
      throw new IllegalArgumentException("Draft page coordinates are invalid");
    }
    return jdbc.query(DRAFT_SELECT + "where true" + ORGANIZATION_FILTER
        + " order by created_at desc, draft_id limit ? offset ?",
        CalibrationDraftRepository::mapDraft, organizations.organizationFilter(), limit, offset);
  }

  /**
   * Counts all persisted drafts.
   */
  @Override
  public long countAll() {
    Long count = jdbc.queryForObject("select count(*) from llm.calibration_drafts where true" + ORGANIZATION_FILTER,
        Long.class, organizations.organizationFilter());
    return count == null ? 0 : count;
  }

  /**
   * Checks whether a draft has the expected revision.
   */
  @Override
  public boolean hasRevision(UUID draftId, long expectedRevision) {
    Boolean matches = jdbc.queryForObject(
        "select exists (select 1 from llm.calibration_drafts where draft_id = ? and revision = ?)",
        Boolean.class, draftId, expectedRevision);
    return Boolean.TRUE.equals(matches);
  }

  /**
   * Finds pinned resources and skills selected for a draft.
   */
  @Override
  public Optional<ResourceSelection> findResourceSelection(UUID draftId) {
    Map<String, UUID> resources = new HashMap<>();
    List<ResourceRow> resourceRows = jdbc.query(
        "select resource_kind, coalesce(resource_version_id, resource_id) as selected_id"
            + " from llm.calibration_draft_resources where draft_id = ?",
        (rs, row) -> new ResourceRow(rs.getString("resource_kind"), rs.getObject("selected_id", UUID.class)),
        draftId);
    resourceRows.forEach(resource -> resources.put(resource.kind(), resource.resourceId()));
    List<UUID> skills = jdbc.query("select skill_version_id from llm.calibration_draft_skills"
        + " where draft_id = ? order by execution_order", (rs, row) -> rs.getObject("skill_version_id", UUID.class),
        draftId);
    Boolean draftExists = jdbc.queryForObject(
        "select exists(select 1 from llm.calibration_drafts where draft_id = ?)", Boolean.class, draftId);
    if (!Boolean.TRUE.equals(draftExists)) {
      return Optional.empty();
    }
    return Optional.of(new ResourceSelection(resources.get("RUBRIC"), resources.get("GOLDEN_SET"),
        resources.get("CHALLENGE"), skills));
  }

  /**
   * Creates a draft with its pinned resource selection.
   */
  @Override
  @Transactional
  public CalibrationDraft create(CalibrationDraft draft, ResourceSelection selection) {
    if (draft == null || selection == null || draft.revision() != 0
        || draft.state() != CalibrationDraftState.DRAFT || draft.consumedAt() != null) {
      throw new IllegalArgumentException("Initial calibration draft is invalid");
    }
    jdbc.update("insert into llm.calibration_drafts (draft_id, course_id, challenge_id, target_type,"
        + " created_by_user_id, revision, state, baseline, created_at, updated_at, consumed_at)"
        + " values (?, ?, ?, ?, ?, 0, 'DRAFT', ?::jsonb, ?, ?, null)", draft.draftId(), draft.courseId(),
        draft.challengeId(), draft.targetType().name(), draft.createdByUserId(), draft.baseline(),
        Timestamp.from(draft.createdAt()), Timestamp.from(draft.updatedAt()));
    insertSelection(draft.draftId(), selection);
    return findById(draft.draftId()).orElseThrow(CalibrationDraftRepository::conflict);
  }

  /**
   * Updates a draft only when its revision matches the expected value.
   */
  @Override
  @Transactional
  public CalibrationDraft update(UUID draftId, long expectedRevision, String baseline, ResourceSelection selection) {
    requireRevision(expectedRevision);
    if (baseline == null || selection == null) {
      throw new IllegalArgumentException("Draft baseline and selection are required");
    }
    int changed = jdbc.update("update llm.calibration_drafts set baseline = ?::jsonb, revision = revision + 1,"
        + " updated_at = now() where draft_id = ? and revision = ? and state = 'DRAFT'",
        baseline, draftId, expectedRevision);
    if (changed == 0) {
      throw conflict();
    }
    jdbc.update("delete from llm.calibration_draft_resources where draft_id = ?", draftId);
    jdbc.update("delete from llm.calibration_draft_skills where draft_id = ?", draftId);
    insertSelection(draftId, selection);
    return findById(draftId).orElseThrow(CalibrationDraftRepository::conflict);
  }

  /**
   * Marks a draft as consumed using an optimistic revision check.
   */
  @Override
  @Transactional
  public CalibrationDraft consume(UUID draftId, long expectedRevision) {
    return transition(draftId, expectedRevision, CalibrationDraftState.CONSUMED);
  }

  /**
   * Marks a draft as abandoned using an optimistic revision check.
   */
  @Override
  @Transactional
  public CalibrationDraft abandon(UUID draftId, long expectedRevision) {
    return transition(draftId, expectedRevision, CalibrationDraftState.ABANDONED);
  }

  private CalibrationDraft transition(UUID draftId, long expectedRevision, CalibrationDraftState state) {
    requireRevision(expectedRevision);
    // now() es el inicio de la transacción: si el borrador se creó en esta misma
    // (confirmación de rúbrica asistida), su created_at es posterior.
    String consumedAt = state == CalibrationDraftState.CONSUMED ? "greatest(now(), created_at)" : "null";
    int changed = jdbc.update("update llm.calibration_drafts set state = ?, revision = revision + 1,"
        + " updated_at = greatest(now(), created_at), consumed_at = " + consumedAt
        + " where draft_id = ? and revision = ? and state = 'DRAFT'", state.name(), draftId, expectedRevision);
    if (changed == 0) {
      throw conflict();
    }
    return findById(draftId).orElseThrow(CalibrationDraftRepository::conflict);
  }

  private void insertSelection(UUID draftId, ResourceSelection selection) {
    insertResource(draftId, "RUBRIC", selection.rubricVersionId());
    insertResource(draftId, "GOLDEN_SET", selection.goldenSetVersionId());
    insertResource(draftId, "CHALLENGE", selection.challengeId());
    for (int index = 0; index < selection.skillVersionIds().size(); index++) {
      UUID skillId = selection.skillVersionIds().get(index);
      if (skillId == null) {
        throw new IllegalArgumentException("Selected skill id is required");
      }
      jdbc.update("insert into llm.calibration_draft_skills (draft_id, skill_version_id, execution_order)"
          + " values (?, ?, ?)", draftId, skillId, index);
    }
  }

  private void insertResource(UUID draftId, String kind, UUID resourceId) {
    if (resourceId != null) {
      jdbc.update("insert into llm.calibration_draft_resources"
          + " (draft_id, resource_kind, resource_id, resource_version_id) values (?, ?, ?, ?)",
          draftId, kind, resourceId, resourceId);
    }
  }

  private static CalibrationDraft mapDraft(ResultSet rs, int ignoredRow) throws SQLException {
    Timestamp consumed = rs.getTimestamp("consumed_at");
    return new CalibrationDraft(new CalibrationDraft.DraftIdentity(rs.getObject("draft_id", UUID.class),
        new CalibrationDraft.DraftScope(rs.getObject("course_id", UUID.class), rs.getObject("challenge_id", UUID.class)),
        TargetType.valueOf(rs.getString("target_type")), rs.getObject("created_by_user_id", UUID.class)),
        new CalibrationDraft.DraftProgress(rs.getLong("revision"),
            CalibrationDraftState.valueOf(rs.getString("state")), rs.getString("baseline")),
        new CalibrationDraft.DraftTimestamps(rs.getTimestamp("created_at").toInstant(),
            rs.getTimestamp("updated_at").toInstant(), consumed == null ? null : consumed.toInstant()));
  }

  private static void requireRevision(long revision) {
    if (revision < 0 || revision == Long.MAX_VALUE) {
      throw new IllegalArgumentException("Draft revision is invalid");
    }
  }

  private static RuntimeException conflict() {
    return new ar.edu.utn.frc.tup.piv.llm.application.exception.CalibrationDraftRevisionConflictException();
  }

  private record ResourceRow(String kind, UUID resourceId) { }
}

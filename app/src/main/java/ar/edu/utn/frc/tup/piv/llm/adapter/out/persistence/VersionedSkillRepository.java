package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillSnapshotPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillCatalogPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillUsagePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillVersionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillArtifact;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillCatalogTag;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillAttachment;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillSnapshot;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillState;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillVersion;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.UsagePage;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** JDBC adapter for the immutable, version-addressed skill model introduced by V45. */
@Repository
public class VersionedSkillRepository
    implements SkillVersionPort, SkillSnapshotPort, SkillUsagePort, SkillCatalogPort {
  /** JDBC column label for exact immutable version identifiers. */
  private static final String SKILL_VERSION_ID_COLUMN = "skill_version_id";
  /** Maximum length accepted by the V45 audit reason column. */
  private static final int MAX_REASON_LENGTH = 64;
  /** Catalog version column. */
  private static final int CATALOG_VERSION_ID = 1;
  /** Catalog artifact column. */
  private static final int CATALOG_ARTIFACT_ID = 2;
  /** Catalog key column. */
  private static final int CATALOG_KEY = 3;
  /** Catalog name column. */
  private static final int CATALOG_NAME = 4;
  /** Catalog description column. */
  private static final int CATALOG_DESCRIPTION = 5;
  /** Catalog visibility column. */
  private static final int CATALOG_VISIBILITY = 6;
  /** Catalog state column. */
  private static final int CATALOG_STATE = 7;
  /** Catalog author column. */
  private static final int CATALOG_AUTHOR = 8;
  /** Catalog order column. */
  private static final int CATALOG_ORDER = 9;
  /** Catalog tags column. */
  private static final int CATALOG_TAGS = 10;
  /** Column of the version number in the catalog query. */
  private static final int CATALOG_VERSION_NUMBER = 11;
  /** Tag identifier column. */
  private static final int TAG_ID = 1;
  /** Tag normalized name column. */
  private static final int TAG_NAME = 2;
  /** Tag display name column. */
  private static final int TAG_DISPLAY = 3;
  /** Tag type column. */
  private static final int TAG_TYPE = 4;
  /**
   * Joins the skill of artifact {@code a} only when it is the caller's or
   *     catalog content (parameter: the organization).
   */
  private static final String ORG_SCOPE =
      "(a.organization_id = ? or a.organization_id is null)";
  /** JDBC access to the service-owned schema. */
  private final JdbcTemplate jdbc;
  /**
   * Caller's organization: it sees its own skills and the catalog, and writes
   *     only its own.
   */
  private final OrganizationScopeContext organizations;

  /** @param jdbcParam JDBC access to the service-owned schema
   * @param organizationsParam caller's organization */
  public VersionedSkillRepository(JdbcTemplate jdbcParam, OrganizationScopeContext organizationsParam) {
    this.jdbc = jdbcParam;
    this.organizations = organizationsParam;
  }

  /** {@inheritDoc} */
  @Override
  public List<CatalogEntry> search(CatalogQuery query) {
    String sql = "select v.skill_version_id,a.artifact_id,a.skill_key,"
        + "a.name,a.description,a.visibility,v.state,v.created_by_user_id,"
        + "coalesce(c.execution_order,0) execution_order,"
        + "coalesce((select string_agg(distinct t.normalized_name, ',' order by t.normalized_name)"
        + " from llm.evaluator_skill_version_tags vt"
        + " join llm.evaluator_skill_catalog_tags t on t.tag_id=vt.tag_id"
        + " where vt.skill_version_id=v.skill_version_id), '') catalog_tags,"
        + "v.version_number "
        + "from llm.evaluator_skill_versions v join llm.evaluator_skill_artifacts a "
        + "on a.artifact_id=v.artifact_id "
        + "left join llm.evaluator_skill_catalog_courses c "
        + "on c.skill_version_id=v.skill_version_id and cast(? as uuid) is not null "
        + "and c.course_id=cast(? as uuid) "
        + "where v.state='AVAILABLE' and (cast(? as uuid) is null or c.course_id is not null) "
        + "and (cast(? as varchar) <> 'GLOBAL_PUBLIC' or a.visibility='PUBLIC') "
        + "and (cast(? as varchar) is null or a.visibility=cast(? as varchar)) "
        + "and (cast(? as uuid) is null or v.created_by_user_id=cast(? as uuid)) "
        + "and (cast(? as varchar) is null or lower(a.name||' '||coalesce(a.description,'')) "
        + "like lower('%'||cast(? as varchar)||'%')) "
        + "and (cast(? as varchar) is null or exists (select 1"
        + " from llm.evaluator_skill_version_tags filter_vt"
        + " join llm.evaluator_skill_catalog_tags filter_t on filter_t.tag_id=filter_vt.tag_id"
        + " where filter_vt.skill_version_id=v.skill_version_id"
        + " and filter_t.normalized_name=lower(cast(? as varchar)))) "
        + "and (a.organization_id=? or a.organization_id is null) "
        + "order by coalesce(c.execution_order,0),a.name,v.skill_version_id";
    Object course = query.courseId();
    Object visibility = query.visibility();
    Object author = query.authorId();
    Object text = query.text();
    Object tag = query.tag();
    return jdbc.query(sql, (rs, row) -> new CatalogEntry(
        rs.getObject(CATALOG_VERSION_ID, UUID.class), rs.getObject(CATALOG_ARTIFACT_ID, UUID.class),
        rs.getString(CATALOG_KEY), rs.getString(CATALOG_NAME), rs.getString(CATALOG_DESCRIPTION),
        rs.getString(CATALOG_VISIBILITY), rs.getString(CATALOG_STATE),
        rs.getObject(CATALOG_AUTHOR, UUID.class), rs.getInt(CATALOG_ORDER),
        splitTags(rs.getString(CATALOG_TAGS)), rs.getInt(CATALOG_VERSION_NUMBER)),
        course, course, course, query.scope(), visibility, visibility, author, author, text, text,
        tag, tag, organizations.organizationFilter());
  }

  private static List<String> splitTags(String tags) {
    return tags == null || tags.isBlank() ? List.of() : List.of(tags.split(","));
  }

  /** {@inheritDoc} */
  @Override
  @Transactional
  public void associate(UUID versionId, UUID courseId, int order, UUID actorId) {
    jdbc.update("insert into llm.evaluator_skill_catalog_courses"
        + "(skill_version_id,course_id,execution_order,created_by_user_id) values (?,?,?,?)"
        + " on conflict (skill_version_id,course_id) do update"
        + " set execution_order=excluded.execution_order",
        versionId, courseId, order, actorId);
  }

  /** {@inheritDoc} */
  @Override
  @Transactional
  public void reorder(UUID courseId, List<UUID> versionIds, UUID actorId) {
    for (int index = 0; index < versionIds.size(); index++) {
      jdbc.update("update llm.evaluator_skill_catalog_courses"
          + " set execution_order=? where course_id=? and skill_version_id=?",
          index, courseId, versionIds.get(index));
    }
  }

  /** {@inheritDoc} */
  @Override
  @Transactional
  public SkillCatalogTag upsertTag(SkillCatalogTag tag, UUID actorId) {
    // A tag always belongs to the organization that writes it, CENTRAL or not:
    // the catalog (no organization, M5) is read-only.
    UUID owner = organizations.organizationForWrite();
    jdbc.update("insert into llm.evaluator_skill_catalog_tags"
        + "(normalized_name,display_name,tag_type,created_by_user_id,organization_id)"
        + " values (?,?,?::llm.skill_tag_type,?,?)"
        + " on conflict(organization_id,normalized_name) do update"
        + " set display_name=excluded.display_name,tag_type=excluded.tag_type",
        tag.name(), tag.displayName(), tag.type().name(), actorId, owner);
    return jdbc.query("select tag_id,normalized_name,display_name,tag_type"
            + " from llm.evaluator_skill_catalog_tags where normalized_name=?"
            + " and organization_id is not distinct from ?",
            (rs, row) -> new SkillCatalogTag(rs.getObject(TAG_ID, UUID.class),
                rs.getString(TAG_NAME), rs.getString(TAG_DISPLAY),
                SkillCatalogTag.TagType.valueOf(rs.getString(TAG_TYPE))), tag.name(), owner)
        .stream().findFirst().orElseThrow();
  }

  /** {@inheritDoc} */
  @Override
  public List<SkillCatalogTag> tags(String scope, UUID courseId) {
    return jdbc.query("select distinct t.tag_id,t.normalized_name,t.display_name,t.tag_type"
            + " from llm.evaluator_skill_catalog_tags t"
            + " join llm.evaluator_skill_version_tags vt on vt.tag_id=t.tag_id"
            + " join llm.evaluator_skill_versions v on v.skill_version_id=vt.skill_version_id"
            + " join llm.evaluator_skill_artifacts a on a.artifact_id=v.artifact_id"
            + " where v.state='AVAILABLE' and ((cast(? as varchar)='GLOBAL_PUBLIC'"
            + " and a.visibility='PUBLIC') or (cast(? as varchar)='COURSE'"
            + " and exists (select 1 from llm.evaluator_skill_catalog_courses c"
            + " where c.skill_version_id=v.skill_version_id and c.course_id=cast(? as uuid))))"
            + " and (t.organization_id=? or t.organization_id is null)"
            + " and (a.organization_id=? or a.organization_id is null)"
            + " order by t.normalized_name",
        (rs, row) -> new SkillCatalogTag(rs.getObject(TAG_ID, UUID.class),
            rs.getString(TAG_NAME), rs.getString(TAG_DISPLAY),
            SkillCatalogTag.TagType.valueOf(rs.getString(TAG_TYPE))), scope, scope, courseId,
        organizations.organizationFilter(), organizations.organizationFilter());
  }

  /** {@inheritDoc} */
  @Override
  @Transactional
  public void attachTag(UUID versionId, String tag, UUID actorId) {
    // The organization's own tag wins over a catalog tag with the same name.
    jdbc.update("insert into llm.evaluator_skill_version_tags(skill_version_id,tag_id)"
        + " select ?,tag_id from llm.evaluator_skill_catalog_tags"
        + " where normalized_name=? and (organization_id=? or organization_id is null)"
        + " order by organization_id nulls last limit 1 on conflict do nothing",
        versionId, tag.trim().toLowerCase(java.util.Locale.ROOT), organizations.organizationFilter());
  }

  /** {@inheritDoc} */
  @Override
  @Transactional
  public void saveCloneAudit(CloneAuditData audit) {
    jdbc.update("insert into llm.evaluator_skill_clone_audits"
        + "(origin_skill_version_id,clone_skill_version_id,origin_incident_id,"
        + "status,marked_by_user_id,marked_at,request_id,traceparent)"
        + " values (?, ?, ?, 'REVIEW_REQUIRED', ?, now(), ?, ?)"
        + " on conflict do nothing", audit.originSkillVersionId(),
        audit.cloneSkillVersionId(), audit.originIncidentId(), audit.markedByUserId(),
        audit.requestId(), audit.traceparent());
  }

  /** {@inheritDoc} */
  @Override
  @Transactional
  public void reviewCloneAudit(CloneAuditReview review) {
    if (review.reviewReasonCode() == null || review.reviewReasonCode().isBlank()) {
      throw new CloneAuditReviewException("CLONE_AUDIT_REVIEW_REASON_REQUIRED");
    }
    if (!"REVIEWED".equals(review.status()) && !"DISMISSED".equals(review.status())) {
      throw new CloneAuditReviewException("CLONE_AUDIT_INVALID_TARGET_STATUS");
    }
    int updated = jdbc.update("update llm.evaluator_skill_clone_audits"
        + " set status=?, reviewed_by_user_id=?, reviewed_at=now(), review_reason_code=?"
        + " where audit_id=? and status='REVIEW_REQUIRED'",
        review.status(), review.reviewedByUserId(), review.reviewReasonCode(), review.auditId());
    if (updated == 0) {
      Integer exists = jdbc.queryForObject("select count(*) from llm.evaluator_skill_clone_audits"
          + " where audit_id=?", Integer.class, review.auditId());
      throw new CloneAuditReviewException(exists != null && exists > 0
          ? "CLONE_AUDIT_ALREADY_RESOLVED" : "CLONE_AUDIT_NOT_FOUND");
    }
  }

  /** Application-visible failure for an invalid clone audit transition. */
  public static final class CloneAuditReviewException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    /** @param message stable application error code */
    public CloneAuditReviewException(String message) {
      super(message);
    }
  }

  /** @param skillKey compatibility key
   * @return artifact when present
   */
  @Override
  public Optional<SkillArtifact> findArtifact(String skillKey) {
    return jdbc.query(
            "select a.artifact_id, a.skill_key, a.artifact_type, a.created_at"
                + " from llm.evaluator_skill_artifacts a where " + ORG_SCOPE + " and a.skill_key = ?",
            (rs, row) -> new SkillArtifact(
                rs.getObject("artifact_id", UUID.class),
                rs.getString("skill_key"),
                rs.getString("artifact_type"),
                instant(rs.getTimestamp("created_at"))),
            organizations.organizationFilter(), skillKey)
        .stream()
        .findFirst();
  }

  /** @param skillVersionId immutable version identifier
   * @return version when present
   */
  @Override
  public Optional<SkillVersion> findVersion(UUID skillVersionId) {
    return jdbc.query(
            versionSelect() + " and v.skill_version_id = ?",
            (rs, row) -> mapVersion(rs),
            organizations.organizationFilter(), skillVersionId)
        .stream()
        .findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public boolean keyInUse(String skillKey) {
    return Boolean.TRUE.equals(jdbc.queryForObject(
        "select exists(select 1 from llm.evaluator_skill_artifacts where skill_key = ?)", Boolean.class, skillKey));
  }

  /** {@inheritDoc} */
  @Override
  public Optional<SkillArtifact> findArtifactByVersion(UUID skillVersionId) {
    return jdbc.query(
            "select a.artifact_id, a.skill_key, a.artifact_type, a.created_at"
                + " from llm.evaluator_skill_artifacts a"
                + " join llm.evaluator_skill_versions v on v.artifact_id = a.artifact_id"
                + " where " + ORG_SCOPE + " and v.skill_version_id = ?",
            (rs, row) -> new SkillArtifact(
                rs.getObject("artifact_id", UUID.class),
                rs.getString("skill_key"),
                rs.getString("artifact_type"),
                instant(rs.getTimestamp("created_at"))),
            organizations.organizationFilter(), skillVersionId)
        .stream()
        .findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public Optional<SkillVersionPort.SkillVersionWithMetadata> findVersionWithMetadata(
      UUID skillVersionId) {
    return jdbc.query(
        "select v.skill_version_id, v.artifact_id, v.version_number, v.content_markdown,"
            + " v.content_hash, v.state, v.created_by_user_id, v.created_at, v.published_at,"
            + " v.source_skill_version_id, a.name,a.description,a.visibility "
            + "from llm.evaluator_skill_versions v "
            + "join llm.evaluator_skill_artifacts a on a.artifact_id=v.artifact_id "
            + "where v.skill_version_id=? and (a.organization_id=? or a.organization_id is null)",
        (rs, row) -> new SkillVersionPort.SkillVersionWithMetadata(mapVersion(rs),
            rs.getString("name"), rs.getString("description"), rs.getString("visibility"),
            rs.getObject("created_by_user_id", UUID.class)), skillVersionId,
        organizations.organizationFilter())
        .stream().findFirst();
  }

  /** @param skillKey compatibility key
   * @param versionNumber family version number
   * @return version when present
   */
  @Override
  public Optional<SkillVersion> findVersion(String skillKey, int versionNumber) {
    return jdbc.query(
            versionSelect() + " and a.skill_key = ? and v.version_number = ?",
            (rs, row) -> mapVersion(rs),
            organizations.organizationFilter(),
            skillKey,
            versionNumber)
        .stream()
        .findFirst();
  }

  /** @param skillKey compatibility key
   * @return all immutable family versions in ascending order
   */
  @Override
  public List<SkillVersion> findVersions(String skillKey) {
    return jdbc.query(
        versionSelect() + " and a.skill_key = ? order by v.version_number, v.skill_version_id",
        (rs, row) -> mapVersion(rs), organizations.organizationFilter(), skillKey);
  }

  /** @param skillKey compatibility key
   * @return newest immutable family version without loading older content */
  @Override
  public Optional<SkillVersion> findLatestVersion(String skillKey) {
    return jdbc.query(
            versionSelect() + " and a.skill_key = ? order by v.version_number desc,"
                + " v.skill_version_id desc limit 1",
            (rs, row) -> mapVersion(rs), organizations.organizationFilter(), skillKey)
        .stream()
        .findFirst();
  }

  /** Locks one artifact family before allocating its next version number.
   * @param skillKey compatibility key
   */
  @Override
  public void lockVersionFamily(String skillKey) {
    jdbc.queryForList("select pg_advisory_xact_lock(hashtextextended(?, 0))",
        "llm:skill-version:" + skillKey);
  }

  /** @param skillKey compatibility key
   * @return metadata from the V44 compatibility projection
   */
  @Override
  public Optional<SkillVersionPort.SkillMetadata> findMetadata(String skillKey) {
    return jdbc.query(
            "select name, description, visibility from llm.evaluator_skill_artifacts"
                + " where skill_key = ? and (organization_id = ? or organization_id is null)",
            (rs, row) -> new SkillVersionPort.SkillMetadata(
                rs.getString("name"), rs.getString("description"), rs.getString("visibility")),
            skillKey, organizations.organizationFilter())
        .stream()
        .findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public List<UUID> findCatalogCourseIds(String skillKey) {
    return jdbc.query("select distinct c.course_id from llm.evaluator_skill_catalog_courses c"
            + " join llm.evaluator_skill_versions v on v.skill_version_id=c.skill_version_id"
            + " join llm.evaluator_skill_artifacts a on a.artifact_id=v.artifact_id"
            + " where a.skill_key=?", (rs, row) -> rs.getObject("course_id", UUID.class), skillKey);
  }

  /** @param skillKey compatibility key
   * @param metadata updated compatibility metadata
   * @return persisted metadata
   */
  @Override
  @Transactional
  public Optional<SkillVersionPort.SkillMetadata> updateMetadata(String skillKey,
      SkillVersionPort.SkillMetadata metadata) {
    int updated = jdbc.update(
        "update llm.evaluator_skill_artifacts set name = ?, description = ?, visibility = ?"
            + " where skill_key = ? and organization_id = ?",
        metadata.name(), metadata.description(), metadata.visibility(), skillKey,
        organizations.organizationFilter());
    return updated == 0 ? Optional.empty() : findMetadata(skillKey);
  }

  /** @param artifact artifact to persist
   * @return persisted artifact
   */
  @Override
  @Transactional
  public SkillArtifact saveArtifact(SkillArtifact artifact) {
    // Nombre y descripción provisorios: updateMetadata los fija después.
    jdbc.update(
        "insert into llm.evaluator_skill_artifacts"
            + " (artifact_id, skill_key, artifact_type, created_at, name, description, tool_type,"
            + " organization_id) values (?, ?, ?, ?, ?, ?, 'SKILL', ?)"
            + " on conflict (skill_key) do nothing",
        artifact.artifactId(),
        artifact.skillKey(),
        artifact.artifactType(),
        Timestamp.from(artifact.createdAt()),
        artifact.skillKey(),
        "",
        organizations.organizationForWrite());
    return findArtifact(artifact.skillKey()).orElseThrow();
  }

  /** @param version immutable version to persist
   * @return persisted version
   */
  @Override
  @Transactional
  public SkillVersion saveVersion(SkillVersion version) {
    jdbc.update(
        "insert into llm.evaluator_skill_versions"
            + " (skill_version_id, artifact_id, version_number, content_markdown, content_hash,"
            + " state, created_by_user_id, created_at, published_at, source_skill_version_id)"
            + " values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
        version.skillVersionId(),
        version.artifactId(),
        version.versionNumber(),
        version.contentMarkdown(),
        version.contentHash(),
        version.state().name(),
        version.createdByUserId(),
        Timestamp.from(version.createdAt()),
        version.publishedAt() == null ? null : Timestamp.from(version.publishedAt()),
        version.sourceSkillVersionId());
    return findVersion(version.skillVersionId()).orElseThrow();
  }

  /** {@inheritDoc} */
  @Override
  @Transactional
  public Optional<SkillVersion> transition(TransitionData transition) {
    Optional<SkillVersion> current = findVersion(transition.versionId());
    if (current.isEmpty()) {
      return Optional.empty();
    }
    jdbc.update(
        "update llm.evaluator_skill_versions set state = ? where skill_version_id = ?",
        transition.target().name(), transition.versionId());
    jdbc.update(
        "insert into llm.evaluator_skill_version_state_history"
            + " (skill_version_id, previous_state, new_state, actor_user_id, reason_code,"
            + " request_id, traceparent) values (?, ?, ?, ?, ?, ?, ?)",
        transition.versionId(),
        current.get().state().name(),
        transition.target().name(),
        transition.actorId(),
        safeReason(transition.reason()),
        transition.requestId(),
        transition.traceparent());
    return findVersion(transition.versionId());
  }

  /** @param snapshot immutable snapshot to persist
   * @return persisted snapshot
   */
  @Override
  @Transactional
  public SkillSnapshot saveSnapshot(SkillSnapshot snapshot) {
    jdbc.update(
        "insert into llm.calibration_skill_snapshots"
            + " (snapshot_id, calibration_run_id, skill_version_id, skill_key, version_number,"
            + " display_name, content_markdown, content_hash, execution_order, captured_at)"
            + " values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)"
            + " on conflict (calibration_run_id, skill_version_id) do nothing",
        snapshot.snapshotId(),
        snapshot.calibrationRunId(),
        snapshot.skillVersionId(),
        snapshot.skillKey(),
        snapshot.versionNumber(),
        snapshot.displayName(),
        snapshot.contentMarkdown(),
        snapshot.contentHash(),
        snapshot.executionOrder(),
        Timestamp.from(snapshot.capturedAt()));
    return snapshot;
  }

  /** {@inheritDoc} */
  @Override
  public boolean hasCalibratedAttachment(UUID artifactId) {
    Boolean found = jdbc.queryForObject(
        "select exists (select 1 from llm.evaluator_skill_attachments att"
            + " join llm.evaluator_skill_versions av on av.skill_version_id = att.skill_version_id"
            + " join llm.active_calibrations ac on ac.course_id = att.course_id"
            + " where av.artifact_id = ? and att.is_active = true and att.challenge_id is null)",
        Boolean.class, artifactId);
    return Boolean.TRUE.equals(found);
  }

  /** @param calibrationRunId calibration run identifier
   * @return snapshots in execution order
   */
  @Override
  public List<SkillSnapshot> findSnapshots(UUID calibrationRunId) {
    return jdbc.query(
        "select snapshot_id, calibration_run_id, skill_version_id, skill_key, version_number,"
            + " display_name, content_markdown, content_hash, execution_order, captured_at"
            + " from llm.calibration_skill_snapshots where calibration_run_id = ?"
            + " order by execution_order, snapshot_id",
        (rs, row) -> new SkillSnapshot(
            rs.getObject("snapshot_id", UUID.class),
            rs.getObject("calibration_run_id", UUID.class),
            rs.getObject(SKILL_VERSION_ID_COLUMN, UUID.class),
            rs.getString("skill_key"),
            rs.getInt("version_number"),
            rs.getString("display_name"),
            rs.getString("content_markdown"),
            rs.getString("content_hash"),
            rs.getInt("execution_order"),
            instant(rs.getTimestamp("captured_at"))),
        calibrationRunId);
  }

  /** @param usage auditable usage fact
   */
  @Override
  @Transactional
  public void recordUsage(Usage usage) {
    jdbc.update(
        "insert into llm.evaluator_skill_usage_history"
            + " (skill_version_id, course_id, challenge_id, calibration_run_id, attempt_id,"
            + " usage_kind, snapshot_hash, used_at, request_id, traceparent)"
            + " values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?) on conflict do nothing",
        usage.skillVersionId(),
        usage.courseId(),
        usage.challengeId(),
        usage.calibrationRunId(),
        usage.attemptId(),
        usage.usageKind(),
        usage.snapshotHash(),
        usage.usedAt() == null ? Timestamp.from(Instant.now()) : Timestamp.from(usage.usedAt()),
        usage.requestId(),
        usage.traceparent());
  }

  /** @param attachment exact version attachment
   * @return persisted attachment
   */
  @Transactional
  @Override
  public SkillAttachment saveAttachment(SkillAttachment attachment) {
    jdbc.update(
        "insert into llm.evaluator_skill_attachments"
            + " (attachment_id, course_id, challenge_id, skill_version_id, is_active,"
            + " execution_order, attached_at, detached_at) values (?, ?, ?, ?, ?, ?, ?, ?)"
            + " on conflict do nothing",
        attachment.attachmentId(),
        attachment.courseId(),
        attachment.challengeId(),
        attachment.skillVersionId(),
        attachment.active(),
        attachment.executionOrder(),
        Timestamp.from(attachment.attachedAt()),
        attachment.detachedAt() == null ? null : Timestamp.from(attachment.detachedAt()));
    return attachment;
  }

  /** @param courseId course/cohort partition key
   * @param challengeId optional challenge scope
   * @return attachments in execution order
   */
  @Override
  public List<SkillAttachment> findAttachments(UUID courseId, UUID challengeId) {
    return jdbc.query(
        "select attachment_id, course_id, challenge_id, skill_version_id, is_active,"
            + " execution_order, attached_at, detached_at from llm.evaluator_skill_attachments"
            + " where course_id = ? and challenge_id is not distinct from ?"
            + " order by execution_order, attachment_id",
        (rs, row) -> new SkillAttachment(
            rs.getObject("attachment_id", UUID.class),
            rs.getObject("course_id", UUID.class),
            rs.getObject("challenge_id", UUID.class),
            rs.getObject(SKILL_VERSION_ID_COLUMN, UUID.class),
            rs.getBoolean("is_active"),
            rs.getInt("execution_order"),
            instant(rs.getTimestamp("attached_at")),
            instant(rs.getTimestamp("detached_at"))),
        courseId,
        challengeId);
  }

  /** {@inheritDoc} */
  @Override
  public void addFavorite(UUID userId, UUID skillVersionId, boolean migratedFromV44) {
    jdbc.update(
        "insert into llm.evaluator_skill_version_favorites"
            + " (user_id, skill_version_id, migrated_from_v44) values (?, ?, ?)"
            + " on conflict (user_id, skill_version_id) do nothing",
        userId, skillVersionId, migratedFromV44);
  }

  /** Pins a favorite and records its initial AVAILABLE state. */
  @Override
  @Transactional
  public void addFavorite(UUID userId, UUID skillVersionId, boolean migratedFromV44,
      String requestId, String traceparent) {
    int inserted = jdbc.update("insert into llm.evaluator_skill_version_favorites "
        + "(user_id, skill_version_id, migrated_from_v44, visibility_at_favorite, availability) "
        + "select ?, ?, ?, a.visibility, 'AVAILABLE' from llm.evaluator_skill_versions v "
        + "join llm.evaluator_skill_artifacts a on a.artifact_id=v.artifact_id "
        + "where v.skill_version_id=? "
        + "on conflict (user_id, skill_version_id) do nothing",
        userId, skillVersionId, migratedFromV44, skillVersionId);
    if (inserted > 0) {
      UUID favoriteId = jdbc.queryForObject("select favorite_id from llm.evaluator_skill_version_favorites "
          + "where user_id=? and skill_version_id=?", UUID.class, userId, skillVersionId);
      jdbc.update("insert into llm.evaluator_skill_favorite_visibility_history "
          + "(favorite_id,previous_status,new_status,changed_by_user_id,reason_code,request_id,traceparent) "
          + "values (?,null,'AVAILABLE',?,'FAVORITE_CREATED',?,?)",
          favoriteId, userId, requestId, traceparent);
    }
  }

  /**
   * Removes a favorite with its visibility history. The history FK is
   * {@code ON DELETE RESTRICT} (V104), so it is deleted first, atomically.
   */
  @Override
  @Transactional
  public void removeFavorite(UUID userId, UUID skillVersionId) {
    jdbc.update(
        "delete from llm.evaluator_skill_favorite_visibility_history where favorite_id in"
            + " (select favorite_id from llm.evaluator_skill_version_favorites"
            + " where user_id = ? and skill_version_id = ?)",
        userId, skillVersionId);
    jdbc.update(
        "delete from llm.evaluator_skill_version_favorites"
            + " where user_id = ? and skill_version_id = ?",
        userId, skillVersionId);
  }

  /** {@inheritDoc} */
  @Override
  public void markExternalFavoritesUnavailable(UUID skillVersionId) {
    markExternalFavoritesUnavailable(skillVersionId, null, null, null);
  }

  /** Updates availability and records every affected favorite transition. */
  @Override
  @Transactional
  public void markExternalFavoritesUnavailable(UUID skillVersionId, UUID actorId,
      String requestId, String traceparent) {
    jdbc.query("update llm.evaluator_skill_version_favorites "
        + "set availability='UNAVAILABLE_PRIVATE_EXTERNAL', "
        + "last_availability_changed_at=now() "
        + "where skill_version_id=? and visibility_at_favorite='PUBLIC' "
        + "and availability='AVAILABLE' returning favorite_id, availability",
        rs -> {
          while (rs.next()) {
            jdbc.update("insert into llm.evaluator_skill_favorite_visibility_history "
                + "(favorite_id,previous_status,new_status,changed_by_user_id,reason_code,"
                + "request_id,traceparent) values (?,?,'UNAVAILABLE_PRIVATE_EXTERNAL',?,'ORIGIN_TURNED_PRIVATE',?,?)",
                rs.getObject("favorite_id", UUID.class), "AVAILABLE", actorId, requestId,
                traceparent);
          }
          return null;
        }, skillVersionId);
  }

  /** {@inheritDoc} */
  @Override
  public SkillVersionPort.SkillReplacement saveReplacement(
      SkillVersionPort.SkillReplacement replacement) {
    jdbc.update(
        "insert into llm.evaluator_skill_replacements"
            + " (failed_calibration_run_id, old_skill_version_id, new_skill_version_id,"
            + " requested_by_user_id) values (?, ?, ?, ?)"
            + " on conflict (failed_calibration_run_id, old_skill_version_id) do nothing",
        replacement.failedRunId(),
        replacement.oldSkillVersionId(),
        replacement.replacementSkillVersionId(),
        replacement.requestedByUserId());
    return replacement;
  }

  /** {@inheritDoc} */
  @Override
  public List<SkillUsagePort.Usage> findUsage(UUID courseId, UUID challengeId,
      UUID skillVersionId, boolean includeHistorical, UsagePage page) {
    // The history only grows, so every read is bounded. LEGACY_UNKNOWN rows
    // are filtered in SQL, not after the fetch, so a page is never left short.
    return jdbc.query(
        "select skill_version_id, course_id, challenge_id, calibration_run_id, attempt_id,"
            + " usage_kind, snapshot_hash, used_at, request_id, traceparent"
            + " from llm.evaluator_skill_usage_history where course_id = ?"
            + " and (cast(? as uuid) is null or challenge_id = cast(? as uuid))"
            + " and (cast(? as uuid) is null or skill_version_id = cast(? as uuid))"
            + " and (? or usage_kind <> 'LEGACY_UNKNOWN')"
            + " order by used_at desc, usage_id desc limit ? offset ?",
        (rs, row) -> new SkillUsagePort.Usage(
          rs.getObject(SKILL_VERSION_ID_COLUMN, UUID.class),
            rs.getObject("course_id", UUID.class),
            rs.getObject("challenge_id", UUID.class),
            rs.getObject("calibration_run_id", UUID.class),
            rs.getObject("attempt_id", UUID.class),
            rs.getString("usage_kind"),
            rs.getString("snapshot_hash"),
            instant(rs.getTimestamp("used_at")),
            rs.getString("request_id"),
            rs.getString("traceparent")),
        courseId, challengeId, challengeId, skillVersionId, skillVersionId,
        includeHistorical, page.effectiveLimit(), page.effectiveOffset());
  }

  private String versionSelect() {
    return "select v.skill_version_id, v.artifact_id, v.version_number, v.content_markdown,"
        + " v.content_hash, v.state, v.created_by_user_id, v.created_at, v.published_at,"
        + " v.source_skill_version_id from llm.evaluator_skill_versions v"
        + " join llm.evaluator_skill_artifacts a on a.artifact_id = v.artifact_id where " + ORG_SCOPE;
  }

  private SkillVersion mapVersion(java.sql.ResultSet rs) throws java.sql.SQLException {
    return new SkillVersion(
        rs.getObject(SKILL_VERSION_ID_COLUMN, UUID.class),
        rs.getObject("artifact_id", UUID.class),
        rs.getInt("version_number"),
        rs.getString("content_markdown"),
        rs.getString("content_hash"),
        SkillState.valueOf(rs.getString("state")),
        rs.getObject("created_by_user_id", UUID.class),
        instant(rs.getTimestamp("created_at")),
        instant(rs.getTimestamp("published_at")),
        rs.getObject("source_skill_version_id", UUID.class));
  }

  private static Instant instant(Timestamp timestamp) {
    return timestamp == null ? null : timestamp.toInstant();
  }

  private static String safeReason(String reason) {
    if (reason == null || reason.isBlank()) {
      return "UNSPECIFIED";
    }
    String normalized = reason.trim().replaceAll("[^A-Za-z0-9_.-]", "_");
    return normalized.substring(0, Math.min(MAX_REASON_LENGTH, normalized.length()));
  }
}

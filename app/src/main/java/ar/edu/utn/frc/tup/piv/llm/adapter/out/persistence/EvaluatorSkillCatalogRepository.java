package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.ActiveEvaluatorSkill;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationEvaluatorSkill;
import ar.edu.utn.frc.tup.piv.llm.application.model.EvaluatorSkillDirective;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationEvaluatorSkillsPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluatorCourseSkillsPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluatorSkillDirectivePort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillMarkdownSanitizer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/**
 * Catálogo de skills del evaluador y sus adjuntos por curso, sobre el
 * versionado: artefacto (clave y metadatos), versiones inmutables y adjuntos.
 * La evaluación, la calibración y el catálogo leen de acá; no hay otra fuente.
 */
@Repository
public class EvaluatorSkillCatalogRepository implements EvaluatorSkillDirectivePort,
    CalibrationEvaluatorSkillsPort, EvaluatorCourseSkillsPort {

  /** Columna skill_key compartida en mapeos JDBC. */
  private static final String COLUMN_SKILL_KEY = "skill_key";
  /** Columna del texto de una skill. */
  private static final String COLUMN_CONTENT = "content_markdown";
  /** Columna del nombre visible de una skill. */
  private static final String COLUMN_DISPLAY_NAME = "display_name";

  /** Estado disponible predeterminado. */
  private static final String STATE_AVAILABLE = "AVAILABLE";

  /** Visibilidad pública predeterminada. */
  private static final String VISIBILITY_PUBLIC = "PUBLIC";

  /** Estado HTTP de las fallas de clonación por entrada inválida. */
  private static final int HTTP_UNPROCESSABLE = 422;

  /** Estado HTTP de la clonación sin versión de origen. */
  private static final int HTTP_CONFLICT = 409;

  /** Largo de la clave que se conserva al agregar el sufijo (la columna admite 64). */
  private static final int HIDDEN_STEM_LENGTH = 56;

  /** Largo del sufijo aleatorio de una clave que otra organización ya tiene. */
  private static final int HIDDEN_SUFFIX_LENGTH = 6;

  /** Columnas del catálogo: metadatos del artefacto y versión más reciente. */
  private static final String CATALOG_COLUMNS = """
        a.skill_key, a.name, a.description, a.tool_type, v.content_markdown as system_instruction,
        a.author_id, v.version_number as version, a.visibility, v.state, v.published_at,
        v.content_hash, a.execution_order, a.cloned_from_skill_key, a.cloned_from_version,
        a.is_audit_flagged
      """;

  /** Artefacto unido a su versión más reciente. */
  private static final String CATALOG_FROM = """
      from llm.evaluator_skill_artifacts a
      join llm.evaluator_skill_versions v on v.artifact_id = a.artifact_id
       and v.version_number = (select max(v2.version_number) from llm.evaluator_skill_versions v2
                               where v2.artifact_id = a.artifact_id)
      """;

  /** Skills que un curso puede ver: las de catálogo y las de su organización
   * (parámetro: el curso). */
  private static final String COURSE_SKILL_SCOPE = """
        (a.organization_id is null or a.organization_id =
          (select o.organization_id from llm.course_organizations o where o.course_id = ?))
      """;

  /** Adjunto activo de curso (sin challenge) del artefacto (parámetro: el curso). */
  private static final String ATTACHED_TO_COURSE = """
      exists (select 1 from llm.evaluator_skill_attachments att
              join llm.evaluator_skill_versions av on av.skill_version_id = att.skill_version_id
              where av.artifact_id = a.artifact_id and att.course_id = ?
                and att.challenge_id is null and att.is_active = true)
      """;

  /** Cualquier adjunto de curso del artefacto, activo o no (parámetro: el curso). */
  private static final String ATTACHED_TO_COURSE_ANY = """
      exists (select 1 from llm.evaluator_skill_attachments att
              join llm.evaluator_skill_versions av on av.skill_version_id = att.skill_version_id
              where av.artifact_id = a.artifact_id and att.course_id = ?
                and att.challenge_id is null)
      """;

  /** Versión que se adjunta: la AVAILABLE más reciente, o la más reciente. */
  private static final String LATEST_PUBLISHED = """
      join lateral (select v.skill_version_id from llm.evaluator_skill_versions v
                    where v.artifact_id = a.artifact_id
                    order by (v.state = 'AVAILABLE') desc, v.version_number desc,
                             v.skill_version_id desc
                    limit 1) latest on true
      """;

  /** Filtro de los adjuntos activos de un curso (parámetro: el curso). */
  private static final String ACTIVE_COURSE_ROWS =
      " where course_id = ? and challenge_id is null and is_active = true";

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;

  /** Política compartida de contenido clonado. */
  private final SkillMarkdownSanitizer sanitizer;

  /** Organización de la llamada: lee suyas y de catálogo, escribe suyas. */
  private final OrganizationScopeContext organizations;

  /** @param jdbcParam plantilla JDBC del datasource propio del servicio.
   * @param sanitizerParam política compartida para validar contenido clonado.
   * @param organizationsParam organización de la llamada */
  public EvaluatorSkillCatalogRepository(JdbcTemplate jdbcParam, SkillMarkdownSanitizer sanitizerParam,
      OrganizationScopeContext organizationsParam) {
    this.jdbc = jdbcParam;
    this.sanitizer = sanitizerParam;
    this.organizations = organizationsParam;
  }

  /** Lista el catálogo de skills públicas o de catálogo.
   * @return el catálogo ordenado por orden de ejecución y clave. */
  public List<EvaluatorSkill> listCatalog() {
    return jdbc.query(
        "select " + CATALOG_COLUMNS + CATALOG_FROM + """
        where a.visibility = 'PUBLIC' and (a.organization_id = ? or a.organization_id is null)
        order by a.execution_order asc, a.skill_key asc
        """,
        (rs, row) -> mapSkill(rs), organizations.organizationFilter());
  }

  /** Lista el catálogo según la visibilidad del llamador y la etiqueta.
   * @param callerUserId usuario llamador (puede ser null).
   * @param tag etiqueta opcional de filtro.
   * @return las skills visibles para el usuario. */
  public List<EvaluatorSkill> listCatalog(UUID callerUserId, String tag) {
    boolean filtered = tag != null && !tag.isBlank();
    String tagFilter = filtered
        ? """
          and exists (select 1 from llm.evaluator_skill_version_tags vt
                      join llm.evaluator_skill_catalog_tags t on t.tag_id = vt.tag_id
                      where vt.skill_version_id = v.skill_version_id
                        and t.normalized_name = lower(trim(?)))
          """
        : "";
    String sql = "select distinct " + CATALOG_COLUMNS + CATALOG_FROM + """
        where (a.visibility = 'PUBLIC' or a.author_id = ?)
          and (a.organization_id = ? or a.organization_id is null)
        """ + tagFilter + """
        order by a.execution_order asc, a.skill_key asc
        """;
    UUID organization = organizations.organizationFilter();
    if (filtered) {
      return jdbc.query(sql, (rs, row) -> mapSkill(rs), callerUserId, organization, tag.trim());
    }
    return jdbc.query(sql, (rs, row) -> mapSkill(rs), callerUserId, organization);
  }

  /** Busca una skill por su clave canónica.
   * @param skillKey clave a buscar.
   * @return la skill si existe y es accesible para la organización. */
  public Optional<EvaluatorSkill> findByKey(String skillKey) {
    return jdbc.query(
        "select " + CATALOG_COLUMNS + CATALOG_FROM + """
        where a.skill_key = ? and (a.organization_id = ? or a.organization_id is null)
        """,
        (rs, row) -> mapSkill(rs),
        skillKey, organizations.organizationFilter()).stream().findFirst();
  }

  /** Obtiene la instrucción de la versión más reciente validando visibilidad.
   * @param skillKey clave de la skill.
   * @param callerUserId id del docente que solicita la lectura.
   * @return la instrucción si existe y es accesible. */
  public Optional<String> getSystemInstruction(String skillKey, UUID callerUserId) {
    return jdbc.query(
        "select v.content_markdown " + CATALOG_FROM + """
        where a.skill_key = ? and (a.visibility = 'PUBLIC' or a.author_id = ?)
          and (a.organization_id = ? or a.organization_id is null)
        """,
        (rs, row) -> rs.getString(COLUMN_CONTENT),
        skillKey,
        callerUserId,
        organizations.organizationFilter()).stream().findFirst();
  }

  /** Lista las skills del catálogo visibles para el curso con su estado de adjunto.
   * @param courseId curso a consultar.
   * @return las skills con su estado de activación, ordenadas por orden y clave. */
  public List<CourseSkillView> findCourseSkills(UUID courseId) {
    return jdbc.query(
        "select " + CATALOG_COLUMNS + ", " + ATTACHED_TO_COURSE + " as is_active "
            + CATALOG_FROM + """
        where (a.visibility = 'PUBLIC' or\s""" + ATTACHED_TO_COURSE_ANY + """
        ) and\s""" + COURSE_SKILL_SCOPE + """
        order by a.execution_order asc, a.skill_key asc
        """,
        (rs, row) -> mapCourseSkill(rs),
        courseId, courseId, courseId);
  }

  /** Adjuntos activos del curso con la versión fijada en cada uno.
   * @param courseId curso a consultar.
   * @return las skills activas del curso en orden de ejecución. */
  public List<AttachedSkill> findAttachedSkills(UUID courseId) {
    return jdbc.query("""
        select a.skill_key, a.name, v.content_markdown, v.skill_version_id, att.execution_order
        from llm.evaluator_skill_attachments att
        join llm.evaluator_skill_versions v on v.skill_version_id = att.skill_version_id
        join llm.evaluator_skill_artifacts a on a.artifact_id = v.artifact_id
        where att.course_id = ? and att.challenge_id is null and att.is_active = true
          and\s""" + COURSE_SKILL_SCOPE + """
        order by att.execution_order asc, a.skill_key asc
        """,
        (rs, row) -> new AttachedSkill(
            rs.getString(COLUMN_SKILL_KEY),
            rs.getString("name"),
            rs.getString(COLUMN_CONTENT),
            rs.getObject("skill_version_id", UUID.class),
            rs.getInt("execution_order")),
        courseId, courseId);
  }

  /** {@inheritDoc} */
  @Override
  public List<EvaluatorSkillDirective> findActiveDirectives(UUID courseId) {
    return findAttachedSkills(courseId).stream()
        .map(skill -> new EvaluatorSkillDirective(
            skill.skillKey(), skill.name(), skill.systemInstruction()))
        .toList();
  }

  /** {@inheritDoc} */
  @Override
  public Optional<List<EvaluatorSkillDirective>> findGovernedDirectives(
      UUID courseId, UUID challengeId) {
    return governingRunWithProfile(courseId, challengeId).map(this::frozenDirectives);
  }

  // Las skills que vio la calibración: su foto por corrida. Una corrida derivada
  // anterior a que heredara la foto de su original (corrección de notas) tiene el
  // perfil con las skills pero no las filas: se leen del perfil congelado, que es
  // lo mismo que vieron A y B al calibrar, nunca "ninguna".
  private List<EvaluatorSkillDirective> frozenDirectives(UUID runId) {
    List<EvaluatorSkillDirective> snapshots = jdbc.query(
        "select skill_key, display_name, content_markdown from llm.calibration_skill_snapshots"
            + " where calibration_run_id = ? order by execution_order, snapshot_id",
        (rs, row) -> new EvaluatorSkillDirective(rs.getString(COLUMN_SKILL_KEY),
            rs.getString(COLUMN_DISPLAY_NAME), rs.getString(COLUMN_CONTENT)),
        runId);
    if (!snapshots.isEmpty()) {
      return snapshots;
    }
    return jdbc.query(
        "select skill ->> 'skillKey' as skill_key, skill ->> 'displayName' as display_name,"
            + " skill ->> 'contentMarkdown' as content_markdown"
            + " from llm.calibration_runs r join llm.evaluation_profile_snapshots p on p.id = r.profile_snapshot_id"
            + " cross join lateral jsonb_array_elements(coalesce(p.profile_content -> 'profile' -> 'skills',"
            + " '[]'::jsonb)) with ordinality as item(skill, position)"
            + " where r.id = ? order by (skill ->> 'executionOrder')::int, position",
        (rs, row) -> new EvaluatorSkillDirective(rs.getString(COLUMN_SKILL_KEY),
            rs.getString(COLUMN_DISPLAY_NAME), rs.getString(COLUMN_CONTENT)),
        runId);
  }

  /** Corrida que rige la evaluación si tiene foto de skills: la misma de la
   * rúbrica, sin buscar otra.
   * @param courseId curso del intento
   * @param challengeId desafío del intento, o null
   * @return la corrida, o vacío si no tiene foto de skills */
  private Optional<UUID> governingRunWithProfile(UUID courseId, UUID challengeId) {
    return GoverningCalibrationQuery.find(jdbc, challengeId, courseId)
        .filter(GoverningCalibrationQuery.Governing::hasProfile)
        .map(GoverningCalibrationQuery.Governing::runId);
  }

  /** {@inheritDoc} */
  @Override
  @Transactional
  public void alignCourseSkills(UUID courseId, UUID runId) {
    Boolean hasProfile = jdbc.queryForObject(
        "select profile_snapshot_id is not null from llm.calibration_runs where id = ?",
        Boolean.class, runId);
    if (!Boolean.TRUE.equals(hasProfile)) {
      return;
    }
    List<PinnedVersion> pinned = jdbc.query(
        "select skill_version_id, execution_order from llm.calibration_skill_snapshots"
            + " where calibration_run_id = ? order by execution_order, snapshot_id",
        (rs, row) -> new PinnedVersion(
            rs.getObject("skill_version_id", UUID.class), rs.getInt("execution_order")),
        runId);
    Set<UUID> keep = pinned.stream().map(PinnedVersion::versionId).collect(Collectors.toSet());
    for (UUID active : jdbc.queryForList(
        "select skill_version_id from llm.evaluator_skill_attachments"
            + " where course_id = ? and challenge_id is null and is_active = true",
        UUID.class, courseId)) {
      if (!keep.contains(active)) {
        jdbc.update("update llm.evaluator_skill_attachments set is_active = false,"
            + " detached_at = now() where course_id = ? and challenge_id is null"
            + " and is_active = true and skill_version_id = ?", courseId, active);
      }
    }
    for (PinnedVersion item : pinned) {
      int updated = jdbc.update("update llm.evaluator_skill_attachments set is_active = true,"
          + " detached_at = null, execution_order = ? where course_id = ?"
          + " and challenge_id is null and skill_version_id = ?",
          item.executionOrder(), courseId, item.versionId());
      if (updated == 0) {
        jdbc.update("insert into llm.evaluator_skill_attachments (course_id, challenge_id,"
            + " skill_version_id, is_active, execution_order, attached_at)"
            + " values (?, null, ?, true, ?, now())",
            courseId, item.versionId(), item.executionOrder());
      }
    }
  }

  /** {@inheritDoc} */
  @Override
  @Transactional
  public void replaceActiveAttachments(UUID courseId, List<UUID> versionIds) {
    Set<UUID> keep = new HashSet<>(versionIds);
    for (UUID active : jdbc.queryForList(
        "select skill_version_id from llm.evaluator_skill_attachments"
            + ACTIVE_COURSE_ROWS,
        UUID.class, courseId)) {
      if (!keep.contains(active)) {
        jdbc.update("update llm.evaluator_skill_attachments set is_active = false,"
            + " detached_at = now()" + ACTIVE_COURSE_ROWS + " and skill_version_id = ?",
            courseId, active);
      }
    }
    for (int order = 0; order < versionIds.size(); order++) {
      int updated = jdbc.update("update llm.evaluator_skill_attachments set execution_order = ?"
          + ACTIVE_COURSE_ROWS + " and skill_version_id = ?", order, courseId, versionIds.get(order));
      if (updated == 0) {
        jdbc.update("insert into llm.evaluator_skill_attachments (course_id, challenge_id,"
            + " skill_version_id, is_active, execution_order, attached_at)"
            + " values (?, null, ?, true, ?, now())", courseId, versionIds.get(order), order);
      }
    }
  }

  /** {@inheritDoc} */
  @Override
  public boolean isGoverningSkillsOutdated(UUID courseId, UUID runId) {
    boolean governs = GoverningCalibrationQuery.find(jdbc, null, courseId)
        .filter(GoverningCalibrationQuery.Governing::hasProfile)
        .map(governing -> governing.runId().equals(runId))
        .orElse(false);
    if (!governs) {
      return false;
    }
    Set<UUID> pinned = new HashSet<>(jdbc.queryForList(
        "select skill_version_id from llm.calibration_skill_snapshots"
            + " where calibration_run_id = ?", UUID.class, runId));
    Set<UUID> attached = new HashSet<>(jdbc.queryForList(
        "select skill_version_id from llm.evaluator_skill_attachments"
            + " where course_id = ? and challenge_id is null and is_active = true",
        UUID.class, courseId));
    return !pinned.equals(attached);
  }

  /** Versión fijada en la foto de una corrida y su orden de ejecución.
   * @param versionId versión de skill
   * @param executionOrder orden de ejecución dentro del curso */
  private record PinnedVersion(UUID versionId, int executionOrder) { }

  /** {@inheritDoc} */
  @Override
  public List<ActiveEvaluatorSkill> findActiveSkills(UUID courseId) {
    return findAttachedSkills(courseId).stream()
        .map(skill -> new ActiveEvaluatorSkill(skill.skillKey(), skill.systemInstruction()))
        .toList();
  }

  /** {@inheritDoc} */
  @Override
  public List<CalibrationEvaluatorSkill> findActiveCalibrationSkills(UUID courseId) {
    return findAttachedSkills(courseId).stream()
        .map(skill -> new CalibrationEvaluatorSkill(
            skill.skillKey(), skill.name(), skill.systemInstruction()))
        .toList();
  }

  /** Guarda la versión del conjunto de skills con la que corre una corrida.
   * @param runId corrida de calibración.
   * @param version huella del conjunto de skills activas del curso. */
  @Override
  public void saveCalibrationSkillsVersion(UUID runId, String version) {
    jdbc.update("update llm.calibration_runs set skills_version = ? where id = ?", version, runId);
  }

  /** Lee la versión de skills con la que corrió una corrida.
   * @param runId corrida de calibración.
   * @return la versión, o vacío si no se registró. */
  @Override
  public Optional<String> findCalibrationSkillsVersion(UUID runId) {
    List<String> found =
        jdbc.query(
            "select skills_version from llm.calibration_runs where id = ?",
            (rs, row) -> rs.getString("skills_version"),
            runId);
    return found.isEmpty() ? Optional.empty() : Optional.ofNullable(found.get(0));
  }

  /** Toma un lock de transacción sobre las skills del curso, para que dos cambios del
   * mismo curso no se mezclen. Se libera al cerrar la transacción.
   * @param courseId curso cuyas skills se van a cambiar. */
  @Override
  public void lockCourse(UUID courseId) {
    jdbc.queryForList(
        "select pg_advisory_xact_lock(hashtextextended(?, 0))",
        "llm:evaluator-skills:" + courseId);
  }

  /** Reemplaza los adjuntos del curso con las skills de catálogo públicas.
   * @param courseId curso a actualizar.
   * @param activeKeys claves de las skills que deben quedar activas. */
  @Transactional
  public void updateCourseSkills(UUID courseId, Collection<String> activeKeys) {
    updateCourseSkills(courseId, activeKeys, null);
  }

  /** {@inheritDoc} */
  @Override
  public void lockCalibrationSkills(UUID courseId) {
    lockCourse(courseId);
  }

  /** Indica si el curso ya tiene una selección explícita de skills.
   * @param courseId curso a consultar
   * @return true cuando existe algún adjunto de curso, aunque todos estén inactivos */
  public boolean hasCourseSkillAssignments(UUID courseId) {
    Boolean assigned = jdbc.queryForObject(
        "select exists (select 1 from llm.evaluator_skill_attachments"
            + " where course_id = ? and challenge_id is null)",
        Boolean.class, courseId);
    return Boolean.TRUE.equals(assigned);
  }

  /** Reemplaza el adjunto de las skills visibles: la activa queda en su última
   * versión salvo que el curso ya la tenga (se conserva); la inactiva lo pierde.
   * @param courseId curso a actualizar.
   * @param activeKeys claves de las skills que deben quedar activas.
   * @param callerUserId identidad cuyas skills privadas pueden activarse, o null. */
  @Transactional
  @Override
  public void updateCourseSkills(UUID courseId, Collection<String> activeKeys, UUID callerUserId) {
    var catalog = callerUserId == null ? listCatalog() : listCatalog(callerUserId, null);
    Set<String> activeSet = activeKeys != null ? new HashSet<>(activeKeys) : Set.of();
    for (var skill : catalog) {
      if (activeSet.contains(skill.skillKey())) {
        attach(courseId, skill.skillKey());
      } else {
        detach(courseId, skill.skillKey());
      }
    }
  }

  private void attach(UUID courseId, String skillKey) {
    jdbc.update("""
        insert into llm.evaluator_skill_attachments
          (course_id, challenge_id, skill_version_id, is_active, execution_order, attached_at)
        select ?, null, latest.skill_version_id, true, a.execution_order, now()
        from llm.evaluator_skill_artifacts a
        """ + LATEST_PUBLISHED + """
        where a.skill_key = ?
          and not exists (select 1 from llm.evaluator_skill_attachments att
                          join llm.evaluator_skill_versions av
                            on av.skill_version_id = att.skill_version_id
                          where av.artifact_id = a.artifact_id and att.course_id = ?
                            and att.challenge_id is null and att.is_active = true)
        """,
        courseId, skillKey, courseId);
  }

  private void detach(UUID courseId, String skillKey) {
    jdbc.update("""
        update llm.evaluator_skill_attachments att
           set is_active = false, detached_at = now()
         where att.course_id = ? and att.challenge_id is null and att.is_active = true
           and att.skill_version_id in (select v.skill_version_id
                                        from llm.evaluator_skill_versions v
                                        join llm.evaluator_skill_artifacts a
                                          on a.artifact_id = v.artifact_id
                                        where a.skill_key = ?)
        """, courseId, skillKey);
    // Una skill visible sin ningún adjunto queda registrada como inactiva, como antes.
    jdbc.update("""
        insert into llm.evaluator_skill_attachments
          (course_id, challenge_id, skill_version_id, is_active, execution_order, attached_at,
           detached_at)
        select ?, null, latest.skill_version_id, false, a.execution_order, now(), now()
        from llm.evaluator_skill_artifacts a
        """ + LATEST_PUBLISHED + """
        where a.skill_key = ? and not\s""" + ATTACHED_TO_COURSE_ANY,
        courseId, skillKey, courseId);
  }

  /** Crea una skill nueva en la organización de la llamada: artefacto y versión 1.
   * @param skill skill a crear; su clave debe estar libre en todo el servicio.
   * @return la skill creada. */
  @Transactional
  public EvaluatorSkill createSkill(EvaluatorSkill skill) {
    if (keyInUseAnywhere(skill.skillKey())) {
      throw new CodedException(CatalogCodes.CONFLICT, "La clave de skill ya existe");
    }
    UUID artifactId = UUID.randomUUID();
    String hash = skill.contentHash() != null && !skill.contentHash().isBlank()
        ? skill.contentHash()
        : computeSha256(skill.systemInstruction());
    jdbc.update(
        """
        insert into llm.evaluator_skill_artifacts (artifact_id, skill_key, artifact_type, name,
          description, tool_type, visibility, author_id, organization_id, is_audit_flagged,
          cloned_from_skill_key, cloned_from_version, execution_order)
        values (?, ?, 'MARKDOWN', ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
        """,
        artifactId, skill.skillKey(), skill.name(), skill.description(), skill.toolType(),
        skill.visibility(), skill.authorId(), organizations.organizationForWrite(),
        skill.isAuditFlagged(), skill.clonedFromSkillKey(), skill.clonedFromVersion(),
        skill.executionOrder());
    jdbc.update(
        """
        insert into llm.evaluator_skill_versions (skill_version_id, artifact_id, version_number,
          content_markdown, content_hash, state, created_by_user_id, published_at)
        values (?, ?, 1, ?, ?, ?, ?, ?)
        """,
        UUID.randomUUID(), artifactId, skill.systemInstruction(), hash, skill.state(),
        skill.authorId(),
        Timestamp.from(skill.publishedAt() != null ? skill.publishedAt() : Instant.now()));
    return findByKey(skill.skillKey()).orElseThrow();
  }

  private boolean keyInUseAnywhere(String skillKey) {
    return Boolean.TRUE.equals(jdbc.queryForObject(
        "select exists(select 1 from llm.evaluator_skill_artifacts where skill_key = ?)",
        Boolean.class, skillKey));
  }

  private String hiddenKey(String base) {
    String candidate;
    do {
      String stem = base.length() > HIDDEN_STEM_LENGTH ? base.substring(0, HIDDEN_STEM_LENGTH) : base;
      candidate = stem + "-" + UUID.randomUUID().toString().substring(0, HIDDEN_SUFFIX_LENGTH);
    } while (keyInUseAnywhere(candidate));
    return candidate;
  }

  /** Clona una skill pública como copia privada del usuario destino (D-120).
   * @param originKey clave de la skill origen.
   * @param targetKey nueva clave de la skill clonada.
   * @param targetName nuevo nombre visible.
   * @param targetAuthorId id del autor de la copia.
   * @return la nueva skill clonada; falla si el origen no es público. */
  @Transactional
  public EvaluatorSkill cloneSkill(String originKey, String targetKey, String targetName, UUID targetAuthorId) {
    EvaluatorSkill origin = findByKey(originKey)
        .orElseThrow(() -> legacyUnprocessable(
            CatalogCodes.LLM_SKILL_ORIGIN_NOT_FOUND,
            "La skill origen '" + originKey + "' no existe",
            Map.of("originKey", originKey)));
    if (!VISIBILITY_PUBLIC.equals(origin.visibility())) {
      throw legacyUnprocessable(
          CatalogCodes.LLM_SKILL_SOURCE_NOT_PUBLIC,
          "Sólo se pueden clonar skills públicas; '" + originKey + "' es " + origin.visibility(),
          Map.of("originKey", originKey, "visibility", origin.visibility()));
    }
    if (findByKey(targetKey).isPresent()) {
      throw legacyUnprocessable(
          CatalogCodes.LLM_SKILL_TARGET_ALREADY_EXISTS,
          "La clave de skill '" + targetKey + "' ya está en uso",
          Map.of("targetKey", targetKey));
    }

    // La clave es única en el servicio: si la tiene otra organización
    // no se avisa y se usa una libre.
    String cloneKey = keyInUseAnywhere(targetKey) ? hiddenKey(targetKey) : targetKey;
    var sanitized = sanitizer.sanitize(origin.systemInstruction());
    UUID sourceVersionId = jdbc.query("select v.skill_version_id from llm.evaluator_skill_artifacts a "
        + "join llm.evaluator_skill_versions v on v.artifact_id=a.artifact_id "
        + "where a.skill_key=? order by v.version_number desc,v.skill_version_id desc limit 1",
        (rs, row) -> rs.getObject("skill_version_id", UUID.class), originKey).stream()
        .findFirst().orElseThrow(() -> new CodedException(
            CatalogCodes.SKILL_VERSION_NOT_FOUND,
            "SKILL_SOURCE_VERSION_NOT_FOUND",
            Map.of("skillKey", originKey)).withHttpStatus(HTTP_CONFLICT));
    UUID targetArtifactId = UUID.randomUUID();
    jdbc.update("insert into llm.evaluator_skill_artifacts (artifact_id, skill_key, artifact_type,"
        + " name, description, tool_type, visibility, author_id, organization_id, is_audit_flagged,"
        + " cloned_from_skill_key, cloned_from_version, execution_order)"
        + " values (?, ?, 'MARKDOWN', ?, ?, ?, 'PRIVATE', ?, ?, false, ?, ?, ?)",
        targetArtifactId, cloneKey,
        targetName != null && !targetName.isBlank() ? targetName : origin.name() + " (Copia)",
        origin.description(), origin.toolType(), targetAuthorId, organizations.organizationForWrite(),
        originKey, origin.version(), origin.executionOrder());
    UUID targetVersionId = UUID.randomUUID();
    jdbc.update("insert into llm.evaluator_skill_versions (skill_version_id,artifact_id,version_number,"
        + "content_markdown,content_hash,state,created_by_user_id,created_at,published_at,"
        + "source_skill_version_id) values (?,?,1,?,?,?, ?,now(),now(),?)",
        targetVersionId, targetArtifactId, sanitized.markdown(),
        sanitized.contentHash(), STATE_AVAILABLE, targetAuthorId, sourceVersionId);
    jdbc.update("insert into llm.evaluator_skill_catalog_courses "
        + "(skill_version_id,course_id,execution_order,created_by_user_id) "
        + "select ?,course_id,execution_order,? from llm.evaluator_skill_catalog_courses "
        + "where skill_version_id=? on conflict (skill_version_id,course_id) do nothing",
        targetVersionId, targetAuthorId, sourceVersionId);
    jdbc.update("insert into llm.evaluator_skill_version_tags (skill_version_id,tag_id) "
        + "select ?,tag_id from llm.evaluator_skill_version_tags where skill_version_id=? "
        + "on conflict (skill_version_id,tag_id) do nothing", targetVersionId, sourceVersionId);
    jdbc.update("insert into llm.evaluator_skill_clone_audits (origin_skill_version_id,"
        + "clone_skill_version_id,origin_incident_id,flagged,actor_user_id) values (?,?,null,true,?)",
        sourceVersionId, targetVersionId, targetAuthorId);
    return findByKey(cloneKey).orElseThrow();
  }

  /** Registra o actualiza una skill como favorita fijada a la versión dada.
   * @param userId usuario.
   * @param skillKey clave de la skill.
   * @param version versión fijada. */
  @Transactional
  public void addFavorite(UUID userId, String skillKey, int version) {
    jdbc.update(
        """
        insert into llm.evaluator_skill_version_favorites
          (user_id, skill_version_id, created_at, migrated_from_v44)
        select ?, v.skill_version_id, now(), false
        from llm.evaluator_skill_artifacts a
        join llm.evaluator_skill_versions v on v.artifact_id=a.artifact_id
        where a.skill_key=? and v.version_number=?
        on conflict (user_id, skill_version_id) do update set created_at=now()
        """,
        userId,
        skillKey,
        version);
  }

  /** Quita una skill de favoritos del usuario junto con su historial de visibilidad.
   * @param userId usuario.
   * @param skillKey clave de la skill. */
  @Transactional
  public void removeFavorite(UUID userId, String skillKey) {
    jdbc.update(
        "delete from llm.evaluator_skill_favorite_visibility_history h using "
            + "llm.evaluator_skill_version_favorites f, llm.evaluator_skill_versions v, "
            + "llm.evaluator_skill_artifacts a where h.favorite_id=f.favorite_id "
            + "and f.user_id=? and f.skill_version_id=v.skill_version_id "
            + "and v.artifact_id=a.artifact_id and a.skill_key=?",
        userId,
        skillKey);
    jdbc.update(
        "delete from llm.evaluator_skill_version_favorites f using llm.evaluator_skill_versions v, "
            + "llm.evaluator_skill_artifacts a where f.user_id=? and f.skill_version_id=v.skill_version_id "
            + "and v.artifact_id=a.artifact_id and a.skill_key=?",
        userId,
        skillKey);
  }

  /** Consulta si una skill está marcada como favorita por el usuario.
   * @param userId usuario.
   * @param skillKey clave de la skill.
   * @return true si es favorita. */
  public boolean isFavorite(UUID userId, String skillKey) {
    if (userId == null) {
      return false;
    }
    Integer count = jdbc.queryForObject(
        "select count(*) from llm.evaluator_skill_version_favorites f "
            + "join llm.evaluator_skill_versions v on v.skill_version_id=f.skill_version_id "
            + "join llm.evaluator_skill_artifacts a on a.artifact_id=v.artifact_id "
            + "where f.user_id=? and a.skill_key=?",
        Integer.class,
        userId,
        skillKey);
    return count != null && count > 0;
  }

  /** Lista skills favoritas indicando si su versión sigue coincidiendo.
   * @param userId usuario.
   * @return lista de favoritos. */
  public List<SkillFavoriteView> findFavorites(UUID userId) {
    return jdbc.query(
        """
        select f.user_id, a.skill_key, v.version_number as fav_version, a.name, a.description,
               (select max(v2.version_number) from llm.evaluator_skill_versions v2
                 where v2.artifact_id = a.artifact_id) as current_version,
               (a.visibility = 'PUBLIC' or a.author_id = f.user_id) as is_available
        from llm.evaluator_skill_version_favorites f
        join llm.evaluator_skill_versions v on v.skill_version_id=f.skill_version_id
        join llm.evaluator_skill_artifacts a on a.artifact_id=v.artifact_id
        where f.user_id = ?
        order by a.name asc
        """,
        (rs, row) -> {
          int favVer = rs.getInt("fav_version");
          int curVer = rs.getInt("current_version");
          return new SkillFavoriteView(
              rs.getObject("user_id", UUID.class),
              rs.getString(COLUMN_SKILL_KEY),
              favVer,
              rs.getString("name"),
              rs.getString("description"),
              curVer,
              favVer == curVer,
              rs.getBoolean("is_available"));
        },
        userId);
  }

  /** Lista las etiquetas asociadas a la versión más reciente de una skill.
   * @param skillKey clave de la skill.
   * @return lista de etiquetas. */
  public List<String> findTags(String skillKey) {
    return jdbc.query(
        "select t.display_name from llm.evaluator_skill_version_tags vt "
            + "join llm.evaluator_skill_catalog_tags t on t.tag_id=vt.tag_id "
            + "join llm.evaluator_skill_versions v on v.skill_version_id=vt.skill_version_id "
            + "join llm.evaluator_skill_artifacts a on a.artifact_id=v.artifact_id "
            + "where a.skill_key=? and v.version_number=(select max(v2.version_number) "
            + "from llm.evaluator_skill_versions v2 where v2.artifact_id=a.artifact_id) "
            + "order by t.display_name asc",
        (rs, row) -> rs.getString(COLUMN_DISPLAY_NAME),
        skillKey);
  }

  /** Lista todas las etiquetas disponibles para el usuario llamador.
   * @param callerUserId usuario llamador.
   * @return etiquetas disponibles. */
  public List<String> listAvailableTags(UUID callerUserId) {
    return jdbc.query(
        """
        select distinct t.display_name
        from llm.evaluator_skill_catalog_tags t
        join llm.evaluator_skill_version_tags vt on vt.tag_id=t.tag_id
        join llm.evaluator_skill_versions v on v.skill_version_id=vt.skill_version_id
        join llm.evaluator_skill_artifacts a on a.artifact_id=v.artifact_id
        where (t.tag_type = 'CENTRAL' or a.visibility = 'PUBLIC' or a.author_id = ?)
          and (t.organization_id = ? or t.organization_id is null)
          and (a.organization_id = ? or a.organization_id is null)
        order by t.display_name asc
        """,
        (rs, row) -> rs.getString(COLUMN_DISPLAY_NAME),
        callerUserId, organizations.organizationFilter(), organizations.organizationFilter());
  }

  /** Verifica que todas las claves dadas existan en el catálogo visible.
   * @param keys claves a verificar, o {@code null}/vacío.
   * @return true si todas existen (o si {@code keys} es nulo/vacío) */
  public boolean allKeysExist(Collection<String> keys) {
    return allKeysExist(keys, null);
  }

  /** Checks keys against the public catalog and private skills owned by a caller.
   * @param keys requested keys
   * @param callerUserId caller identity, or null for public-only access
   * @return true when every key is visible
   */
  public boolean allKeysExist(Collection<String> keys, UUID callerUserId) {
    if (keys == null || keys.isEmpty()) {
      return true;
    }
    var catalogKeys = (callerUserId == null ? listCatalog() : listCatalog(callerUserId, null))
        .stream().map(EvaluatorSkill::skillKey).collect(Collectors.toSet());
    return catalogKeys.containsAll(keys);
  }

  private EvaluatorSkill mapSkill(ResultSet rs) throws SQLException {
    Timestamp pub = rs.getTimestamp("published_at");
    int version = rs.getInt("version");
    if (version <= 0) {
      version = 1;
    }
    String visibility = rs.getString("visibility");
    if (visibility == null || visibility.isBlank()) {
      visibility = VISIBILITY_PUBLIC;
    }
    String state = rs.getString("state");
    if (state == null || state.isBlank()) {
      state = STATE_AVAILABLE;
    }
    String contentHash = rs.getString("content_hash");
    if (contentHash == null) {
      contentHash = "";
    }
    return new EvaluatorSkill(
        rs.getString(COLUMN_SKILL_KEY),
        rs.getString("name"),
        rs.getString("description"),
        rs.getString("tool_type"),
        rs.getString("system_instruction"),
        rs.getObject("author_id", UUID.class),
        version,
        visibility,
        state,
        pub != null ? pub.toInstant() : null,
        contentHash,
        rs.getInt("execution_order"),
        rs.getString("cloned_from_skill_key"),
        rs.getObject("cloned_from_version", Integer.class),
        rs.getBoolean("is_audit_flagged"));
  }

  private CourseSkillView mapCourseSkill(ResultSet rs) throws SQLException {
    EvaluatorSkill skill = mapSkill(rs);
    return new CourseSkillView(
        skill.skillKey(),
        skill.name(),
        skill.description(),
        skill.toolType(),
        skill.systemInstruction(),
        rs.getBoolean("is_active"),
        skill.authorId(),
        skill.version(),
        skill.visibility(),
        skill.state(),
        skill.publishedAt(),
        skill.contentHash(),
        skill.executionOrder());
  }

  private static CodedException legacyUnprocessable(
      String code, String detail, Map<String, Object> params) {
    return new CodedException(code, detail, params).withHttpStatus(HTTP_UNPROCESSABLE);
  }

  /** Calcula el hash SHA-256 en formato hexadecimal de un texto.
   * @param text texto a hashear.
   * @return hash en formato hexadecimal o cadena vacía si es null. */
  public static String computeSha256(String text) {
    if (text == null) {
      return "";
    }
    try {
      MessageDigest md = MessageDigest.getInstance("SHA-256");
      byte[] digest = md.digest(text.getBytes(StandardCharsets.UTF_8));
      return HexFormat.of().formatHex(digest);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("Algoritmo SHA-256 no disponible", e);
    }
  }

  // Skill del evaluador. @param skillKey clave @param name nombre
  // @param description detalle @param toolType herramienta @param authorId autor
  // @param systemInstruction instrucción @param version versión
  // @param visibility alcance @param state estado @param publishedAt fecha
  // @param contentHash hash @param executionOrder orden @param isAuditFlagged m
  // @param clonedFromSkillKey origen @param clonedFromVersion versión origen
  public record EvaluatorSkill(
      String skillKey,
      String name,
      String description,
      String toolType,
      String systemInstruction,
      UUID authorId,
      int version,
      String visibility,
      String state,
      Instant publishedAt,
      String contentHash,
      int executionOrder,
      String clonedFromSkillKey,
      Integer clonedFromVersion,
      boolean isAuditFlagged) { }

  /** Skill adjunta a un curso con la versión exacta fijada en el adjunto.
   * @param skillKey clave de la skill.
   * @param name nombre visible.
   * @param systemInstruction contenido de la versión adjunta.
   * @param skillVersionId versión adjunta.
   * @param executionOrder orden de ejecución del adjunto. */
  public record AttachedSkill(
      String skillKey,
      String name,
      String systemInstruction,
      UUID skillVersionId,
      int executionOrder) { }

  // Skill del catálogo con su estado de adjunto en un curso.
  // @param skillKey clave @param name nombre @param description detalle
  // @param toolType herramienta @param systemInstruction instrucción
  // @param isActive activa @param authorId autor @param version versión
  // @param visibility alcance @param state estado @param publishedAt fecha
  // @param contentHash hash @param executionOrder orden
  public record CourseSkillView(
      String skillKey,
      String name,
      String description,
      String toolType,
      String systemInstruction,
      boolean isActive,
      UUID authorId,
      int version,
      String visibility,
      String state,
      Instant publishedAt,
      String contentHash,
      int executionOrder) { }

  // Skill marcada como favorita por un usuario.
  // @param userId usuario @param skillKey clave @param version versión fijada
  // @param name nombre @param description descripción
  // @param currentSkillVersion versión actual
  // @param isVersionMatching fijada es la actual @param isAvailable visible
  public record SkillFavoriteView(
      UUID userId,
      String skillKey,
      int version,
      String name,
      String description,
      int currentSkillVersion,
      boolean isVersionMatching,
      boolean isAvailable) { }
}

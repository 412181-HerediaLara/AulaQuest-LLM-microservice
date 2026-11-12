package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.ActiveEvaluatorSkill;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationEvaluatorSkill;
import ar.edu.utn.frc.tup.piv.llm.application.model.EvaluatorSkillDirective;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationEvaluatorSkillsPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluatorCourseSkillsPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluatorSkillDirectivePort;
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

/** Persistencia de las skills de evaluador habilitadas por curso y su catálogo. */
@Repository
public class EvaluatorSkillRepository implements EvaluatorSkillDirectivePort,
    CalibrationEvaluatorSkillsPort, EvaluatorCourseSkillsPort {

  /** Estado disponible predeterminado. */
  private static final String STATE_AVAILABLE = "AVAILABLE";

  /** Visibilidad pública predeterminada. */
  private static final String VISIBILITY_PUBLIC = "PUBLIC";

  /** Estado HTTP histórico de las fallas de clonación por entrada inválida. */
  private static final int HTTP_UNPROCESSABLE = 422;

  /** Estado HTTP histórico de la clonación sin versión de origen. */
  private static final int HTTP_CONFLICT = 409;

  /** Columna skill_key compartida en mapeos JDBC. */
  private static final String COLUMN_SKILL_KEY = "skill_key";
  /** Largo de la clave que se conserva al agregar el sufijo (la columna admite 64). */
  private static final int HIDDEN_STEM_LENGTH = 56;
  /** Largo del sufijo aleatorio de una clave que otra organización ya tiene. */
  private static final int HIDDEN_SUFFIX_LENGTH = 6;

  /**
   * Skills que un curso puede ver: las de catálogo y las de su organización
   *     (parámetro: el curso).
   */
  private static final String COURSE_SKILL_SCOPE = """
        (s.organization_id is null or s.organization_id =
          (select o.organization_id from llm.course_organizations o where o.course_id = ?))
      """;

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;

  /** Shared content policy applied before legacy clone persistence. */
  private final SkillMarkdownSanitizer sanitizer;

  /**
   * Organización de la llamada: ve sus skills y las de catálogo, escribe solo
   *     las suyas.
   */
  private final OrganizationScopeContext organizations;

  /** @param jdbcParam plantilla JDBC del datasource propio del servicio.
   * @param sanitizerParam política compartida para validar contenido clonado.
   * @param organizationsParam organización de la llamada */
  public EvaluatorSkillRepository(JdbcTemplate jdbcParam, SkillMarkdownSanitizer sanitizerParam,
      OrganizationScopeContext organizationsParam) {
    this.jdbc = jdbcParam;
    this.sanitizer = sanitizerParam;
    this.organizations = organizationsParam;
  }

  /** Lista el catálogo de skills públicas o por defecto del evaluador.
   * @return el catálogo ordenado por clave. */
  public List<EvaluatorSkill> listCatalog() {
    return jdbc.query(
        """
        select skill_key, name, description, tool_type, system_instruction, enabled_by_default,
               author_id, version, visibility, state, published_at, content_hash, execution_order,
               cloned_from_skill_key, cloned_from_version, is_audit_flagged
        from llm.evaluator_skills
        where visibility = 'PUBLIC' and (organization_id = ? or organization_id is null)
        order by execution_order asc, skill_key asc
        """,
        (rs, row) -> mapSkill(rs), organizations.organizationFilter());
  }

  /** Lista el catálogo con visibilidad según el llamador y filtro opcional.
   * @param callerUserId usuario llamador (puede ser null).
   * @param tag etiqueta opcional de filtro.
   * @return las skills visibles para el usuario. */
  public List<EvaluatorSkill> listCatalog(UUID callerUserId, String tag) {
    String sql =
        """
        select distinct s.skill_key, s.name, s.description, s.tool_type, s.system_instruction,
               s.enabled_by_default, s.author_id, s.version, s.visibility, s.state, s.published_at,
               s.content_hash, s.execution_order, s.cloned_from_skill_key, s.cloned_from_version,
               s.is_audit_flagged
        from llm.evaluator_skills s
        left join llm.evaluator_skill_tags t on t.skill_key = s.skill_key
        where (s.visibility = 'PUBLIC' or s.author_id = ?)
          and (s.organization_id = ? or s.organization_id is null)
        """
        + (tag != null && !tag.isBlank() ? " and lower(t.tag) = lower(?)" : "")
        + " order by s.execution_order asc, s.skill_key asc";

    UUID organization = organizations.organizationFilter();
    if (tag != null && !tag.isBlank()) {
      return jdbc.query(sql, (rs, row) -> mapSkill(rs), callerUserId, organization, tag.trim());
    }
    return jdbc.query(sql, (rs, row) -> mapSkill(rs), callerUserId, organization);
  }

  /** Busca una skill por su clave canónica.
   * @param skillKey clave a buscar.
   * @return la skill si existe. */
  public Optional<EvaluatorSkill> findByKey(String skillKey) {
    return jdbc.query(
        """
        select skill_key, name, description, tool_type, system_instruction, enabled_by_default,
               author_id, version, visibility, state, published_at, content_hash, execution_order,
               cloned_from_skill_key, cloned_from_version, is_audit_flagged
        from llm.evaluator_skills
        where skill_key = ? and (organization_id = ? or organization_id is null)
        """,
        (rs, row) -> mapSkill(rs),
        skillKey, organizations.organizationFilter()).stream().findFirst();
  }

  /** Obtiene instrucción del sistema de una skill validando visibilidad.
   * @param skillKey clave de la skill.
   * @param callerUserId id del docente que solicita la lectura.
   * @return la instrucción si existe y es accesible. */
  public Optional<String> getSystemInstruction(String skillKey, UUID callerUserId) {
    return jdbc.query(
        """
        select system_instruction
        from llm.evaluator_skills
        where skill_key = ? and (visibility = 'PUBLIC' or author_id = ?)
          and (organization_id = ? or organization_id is null)
        """,
        (rs, row) -> rs.getString("system_instruction"),
        skillKey,
        callerUserId,
        organizations.organizationFilter()).stream().findFirst();
  }

  /** Lista las skills del catálogo con su estado de activación efectivo en el curso.
   * @param courseId curso a consultar.
   * @return las skills con su estado de activación, ordenadas por orden y clave. */
  public List<CourseSkillView> findCourseSkills(UUID courseId) {
    return jdbc.query(
        """
        select s.skill_key, s.name, s.description, s.tool_type, s.system_instruction,
               coalesce(c.is_active, s.enabled_by_default) as is_active,
               s.author_id, s.version, s.visibility, s.state, s.published_at, s.content_hash,
               s.execution_order
        from llm.evaluator_skills s
        left join llm.course_evaluator_skills c on c.skill_key = s.skill_key and c.course_id = ?
        where (s.visibility = 'PUBLIC' or c.skill_key is not null) and
        """ + COURSE_SKILL_SCOPE + """
        order by s.execution_order asc, s.skill_key asc
        """,
        (rs, row) -> mapCourseSkill(rs),
        courseId, courseId);
  }

  /** Lista las skills efectivamente activas para el curso.
   * @param courseId curso a consultar.
   * @return las skills activas del curso. */
  public List<EvaluatorSkill> findActiveByCourse(UUID courseId) {
    return jdbc.query(
        """
        select s.skill_key, s.name, s.description, s.tool_type, s.system_instruction, s.enabled_by_default,
               s.author_id, s.version, s.visibility, s.state, s.published_at, s.content_hash,
               s.execution_order, s.cloned_from_skill_key, s.cloned_from_version, s.is_audit_flagged
        from llm.evaluator_skills s
        left join llm.course_evaluator_skills c on c.skill_key = s.skill_key and c.course_id = ?
        where coalesce(c.is_active, s.enabled_by_default) = true and
        """ + COURSE_SKILL_SCOPE + """
        order by s.execution_order asc, s.skill_key asc
        """,
        (rs, row) -> mapSkill(rs),
        courseId, courseId);
  }

  /** Reads active skill details required by the application service.
   * @param courseId course to inspect
   * @return active skills ordered by configured order
   */
  @Override
  public List<ActiveEvaluatorSkill> findActiveSkills(UUID courseId) {
    return findActiveByCourse(courseId).stream()
        .map(skill -> new ActiveEvaluatorSkill(skill.skillKey(), skill.systemInstruction()))
        .toList();
  }

  /** Finds sanitized active directives for prompt construction.
   * @param courseId owning course
   * @return active directives in configured order */
  @Override
  public List<EvaluatorSkillDirective> findActiveDirectives(UUID courseId) {
    return findActiveByCourse(courseId).stream()
        .map(skill -> new EvaluatorSkillDirective(
            skill.skillKey(), skill.name(), skill.systemInstruction()))
        .toList();
  }

  /** Lista solo las claves de las skills activas del curso.
   * @param courseId curso a consultar.
   * @return las claves de las skills activas del curso. */
  public List<String> findActiveSkillKeysByCourse(UUID courseId) {
    return findActiveByCourse(courseId).stream().map(EvaluatorSkill::skillKey).toList();
  }

  /** Guarda la versión del conjunto de skills con la que corre una corrida.
   * @param runId corrida de calibración.
   * @param version huella del conjunto de skills activas del curso. */
  public void saveRunSkillsVersion(UUID runId, String version) {
    jdbc.update("update llm.calibration_runs set skills_version = ? where id = ?", version, runId);
  }

  /** Lee la versión de skills con la que corrió una corrida.
   * @param runId corrida de calibración.
   * @return la versión, o vacío si no se registró. */
  public Optional<String> findRunSkillsVersion(UUID runId) {
    List<String> found =
        jdbc.query(
            "select skills_version from llm.calibration_runs where id = ?",
            (rs, row) -> rs.getString("skills_version"),
            runId);
    return found.isEmpty() ? Optional.empty() : Optional.ofNullable(found.get(0));
  }

  /** Toma un lock de transacción sobre las skills del curso, para que dos
   * cambios del mismo curso no se mezclen. La clave lleva prefijo para no
   * chocar con otros locks. Se libera al cerrar la transacción.
   * @param courseId curso cuyas skills se van a cambiar. */
  @Override
  public void lockCourse(UUID courseId) {
    jdbc.queryForList(
        "select pg_advisory_xact_lock(hashtextextended(?, 0))",
        "llm:evaluator-skills:" + courseId);
  }

  /** Indica si el curso ya tiene una selección explícita de skills.
   * @param courseId curso a consultar
   * @return true cuando existe una configuración, aunque todas estén inactivas
   */
  public boolean hasCourseSkillAssignments(UUID courseId) {
    Boolean assigned = jdbc.queryForObject(
        "select exists (select 1 from llm.course_evaluator_skills where course_id = ?)",
        Boolean.class, courseId);
    return Boolean.TRUE.equals(assigned);
  }

  /** Reemplaza el estado de activación de todas las skills del catálogo para el
   * curso.
   * @param courseId curso a actualizar.
   * @param activeKeys claves de las skills que deben quedar activas. */
  @Transactional
  public void updateCourseSkills(UUID courseId, Collection<String> activeKeys) {
    updateCourseSkills(courseId, activeKeys, null);
  }

  /** Replaces activation for public skills and private skills owned by the caller.
   * @param courseId course to update
   * @param activeKeys keys to activate
   * @param callerUserId identity whose private skills may be activated
   */
  @Transactional
  @Override
  public void updateCourseSkills(UUID courseId, Collection<String> activeKeys, UUID callerUserId) {
    var catalog = callerUserId == null ? listCatalog() : listCatalog(callerUserId, null);
    Set<String> activeSet = activeKeys != null ? new HashSet<>(activeKeys) : Set.of();
    for (var skill : catalog) {
      boolean active = activeSet.contains(skill.skillKey());
      jdbc.update(
          """
          insert into llm.course_evaluator_skills (course_id, skill_key, is_active, updated_at)
          values (?, ?, ?, now())
          on conflict (course_id, skill_key) do update set is_active = excluded.is_active, updated_at = now()
          """,
          courseId,
          skill.skillKey(),
          active);
    }
  }

  /** Guarda o actualiza una skill calculando hash si no está presente.
   * @param skill skill a persistir. */
  @Transactional
  public void saveSkill(EvaluatorSkill skill) {
    String hash = (skill.contentHash() != null && !skill.contentHash().isBlank())
        ? skill.contentHash()
        : computeSha256(skill.systemInstruction());
    int saved = jdbc.update(
        """
        insert into llm.evaluator_skills (
          skill_key, name, description, tool_type, system_instruction, enabled_by_default,
          author_id, version, visibility, state, published_at, content_hash, execution_order,
          cloned_from_skill_key, cloned_from_version, is_audit_flagged, organization_id
        ) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
        on conflict (skill_key) do update set
          name = excluded.name,
          description = excluded.description,
          tool_type = excluded.tool_type,
          system_instruction = excluded.system_instruction,
          enabled_by_default = excluded.enabled_by_default,
          author_id = excluded.author_id,
          version = excluded.version,
          visibility = excluded.visibility,
          state = excluded.state,
          published_at = excluded.published_at,
          content_hash = excluded.content_hash,
          execution_order = excluded.execution_order,
          cloned_from_skill_key = excluded.cloned_from_skill_key,
          cloned_from_version = excluded.cloned_from_version,
          is_audit_flagged = excluded.is_audit_flagged
        where llm.evaluator_skills.organization_id = excluded.organization_id
        """,
        skill.skillKey(),
        skill.name(),
        skill.description(),
        skill.toolType(),
        skill.systemInstruction(),
        skill.enabledByDefault(),
        skill.authorId(),
        skill.version(),
        skill.visibility(),
        skill.state(),
        skill.publishedAt() != null ? Timestamp.from(skill.publishedAt()) : Timestamp.from(Instant.now()),
        hash,
        skill.executionOrder(),
        skill.clonedFromSkillKey(),
        skill.clonedFromVersion(),
        skill.isAuditFlagged(),
        organizations.organizationForWrite());
    if (saved == 0) {
      // La clave es de otra organización o del catálogo: no se pisa.
      throw new CodedException(CatalogCodes.CONFLICT, "La clave de skill ya existe");
    }
  }

  private boolean keyInUseAnywhere(String skillKey) {
    return Boolean.TRUE.equals(jdbc.queryForObject(
        "select exists(select 1 from llm.evaluator_skills where skill_key = ?)", Boolean.class, skillKey));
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

    // La clave es única en todo el servicio: si la tiene otra organización no
    // se avisa, se usa una libre.
    String cloneKey = keyInUseAnywhere(targetKey) ? hiddenKey(targetKey) : targetKey;
    var sanitized = sanitizer.sanitize(origin.systemInstruction());
    EvaluatorSkill clone = new EvaluatorSkill(
        cloneKey,
        targetName != null && !targetName.isBlank() ? targetName : origin.name() + " (Copia)",
        origin.description(),
        origin.toolType(),
        sanitized.markdown(),
        false,
        targetAuthorId,
        1,
        "PRIVATE",
        STATE_AVAILABLE,
        Instant.now(),
        sanitized.contentHash(),
        origin.executionOrder(),
        originKey,
        origin.version(),
        false);

    saveSkill(clone);
    UUID sourceVersionId = jdbc.query("select v.skill_version_id from llm.evaluator_skill_artifacts a "
        + "join llm.evaluator_skill_versions v on v.artifact_id=a.artifact_id "
        + "where a.skill_key=? order by v.version_number desc,v.skill_version_id desc limit 1",
        (rs, row) -> rs.getObject("skill_version_id", UUID.class), originKey).stream()
        .findFirst().orElseThrow(() -> new CodedException(
            CatalogCodes.SKILL_VERSION_NOT_FOUND,
            "SKILL_SOURCE_VERSION_NOT_FOUND",
            Map.of("skillKey", originKey)).withHttpStatus(HTTP_CONFLICT));
    UUID targetArtifactId = UUID.randomUUID();
    jdbc.update("insert into llm.evaluator_skill_artifacts (artifact_id,skill_key,artifact_type) "
        + "values (?,?,'MARKDOWN')", targetArtifactId, cloneKey);
    UUID targetVersionId = UUID.randomUUID();
    jdbc.update("insert into llm.evaluator_skill_versions (skill_version_id,artifact_id,version_number,"
        + "content_markdown,content_hash,state,created_by_user_id,created_at,source_skill_version_id) "
        + "values (?,?,1,?,?,?, ?,now(),?)", targetVersionId, targetArtifactId, sanitized.markdown(),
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
    return clone;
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
        select f.user_id, a.skill_key, v.version_number as fav_version, s.name, s.description,
               s.version as current_version,
               (s.visibility = 'PUBLIC' or s.author_id = f.user_id) as is_available
        from llm.evaluator_skill_version_favorites f
        join llm.evaluator_skill_versions v on v.skill_version_id=f.skill_version_id
        join llm.evaluator_skill_artifacts a on a.artifact_id=v.artifact_id
        join llm.evaluator_skills s on s.skill_key=a.skill_key
        where f.user_id = ?
        order by s.name asc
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

  /** Asocia una etiqueta a una skill.
   * @param skillKey clave de la skill.
   * @param tag etiqueta.
   * @param tagType CENTRAL o CUSTOM. */
  @Transactional
  public void addTag(String skillKey, String tag, String tagType) {
    // La etiqueta es de la organización que la escribe, sea CENTRAL o no: el catálogo
    // (sin organización, M5) es de solo lectura.
    UUID owner = organizations.organizationForWrite();
    jdbc.update(
        """
        insert into llm.evaluator_skill_catalog_tags (normalized_name, display_name, tag_type, organization_id)
        values (lower(trim(?)), trim(?), ?::llm.skill_tag_type, ?)
        on conflict (organization_id, normalized_name) do nothing
        """,
        tag.trim(),
        tag.trim(),
        tagType,
        owner);
    jdbc.update("insert into llm.evaluator_skill_version_tags (skill_version_id, tag_id) "
        + "select v.skill_version_id,t.tag_id from llm.evaluator_skill_artifacts a "
        + "join llm.evaluator_skill_versions v on v.artifact_id=a.artifact_id "
        + "join llm.evaluator_skill_catalog_tags t on t.normalized_name=lower(trim(?)) "
        + "and t.organization_id is not distinct from ? "
        + "where a.skill_key=? and v.version_number=(select max(v2.version_number) "
        + "from llm.evaluator_skill_versions v2 where v2.artifact_id=a.artifact_id) "
        + "on conflict (skill_version_id,tag_id) do nothing", tag.trim(), owner, skillKey);
  }

  /** Lista las etiquetas asociadas a una skill.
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
        (rs, row) -> rs.getString("display_name"),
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
        join llm.evaluator_skills s on s.skill_key=a.skill_key
        where (t.tag_type = 'CENTRAL' or s.visibility = 'PUBLIC' or s.author_id = ?)
          and (t.organization_id = ? or t.organization_id is null)
          and (s.organization_id = ? or s.organization_id is null)
        order by t.display_name asc
        """,
        (rs, row) -> rs.getString("display_name"),
        callerUserId, organizations.organizationFilter(), organizations.organizationFilter());
  }

  /** Cuenta cuántos cursos tienen esta skill activa.
   * @param skillKey clave de la skill.
   * @return cantidad de cursos. */
  public int countCourseUsages(String skillKey) {
    Integer count = jdbc.queryForObject(
        "select count(*) from llm.course_evaluator_skills where skill_key = ? and is_active = true",
        Integer.class,
        skillKey);
    return count != null ? count : 0;
  }

  /** Marca o desmarca una skill con bandera de auditoría (D-122).
   * @param skillKey clave de la skill.
   * @param flagged true si requiere auditoría. */
  @Transactional
  public void setAuditFlag(String skillKey, boolean flagged) {
    jdbc.update("update llm.evaluator_skills set is_audit_flagged = ? where skill_key = ?", flagged, skillKey);
  }

  /** Encuentra clones creados a partir de una skill origen dada.
   * @param originKey clave origen.
   * @return lista de skills clonadas. */
  public List<EvaluatorSkill> findClones(String originKey) {
    return jdbc.query(
        """
        select skill_key, name, description, tool_type, system_instruction, enabled_by_default,
               author_id, version, visibility, state, published_at, content_hash, execution_order,
               cloned_from_skill_key, cloned_from_version, is_audit_flagged
        from llm.evaluator_skills
        where cloned_from_skill_key = ?
        order by skill_key asc
        """,
        (rs, row) -> mapSkill(rs),
        originKey);
  }

  /** Verifica que todas las claves dadas existan en el catálogo de skills.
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
        rs.getBoolean("enabled_by_default"),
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
    return new CourseSkillView(
        rs.getString(COLUMN_SKILL_KEY),
        rs.getString("name"),
        rs.getString("description"),
        rs.getString("tool_type"),
        rs.getString("system_instruction"),
        rs.getBoolean("is_active"),
        rs.getObject("author_id", UUID.class),
        version,
        visibility,
        state,
        pub != null ? pub.toInstant() : null,
        contentHash,
        rs.getInt("execution_order"));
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

  /** {@inheritDoc} */
  @Override
  public List<CalibrationEvaluatorSkill> findActiveCalibrationSkills(UUID courseId) {
    return findActiveByCourse(courseId).stream()
        .map(skill -> new CalibrationEvaluatorSkill(
            skill.skillKey(), skill.name(), skill.systemInstruction()))
        .toList();
  }

  /** {@inheritDoc} */
  @Override
  public void saveCalibrationSkillsVersion(UUID runId, String version) {
    saveRunSkillsVersion(runId, version);
  }

  /** {@inheritDoc} */
  @Override
  public Optional<String> findCalibrationSkillsVersion(UUID runId) {
    return findRunSkillsVersion(runId);
  }

  /** {@inheritDoc} */
  @Override
  public void lockCalibrationSkills(UUID courseId) {
    lockCourse(courseId);
  }

  // Skill del evaluador con metadatos y versionado.
  public record EvaluatorSkill(
      String skillKey,
      String name,
      String description,
      String toolType,
      String systemInstruction,
      boolean enabledByDefault,
      UUID authorId,
      int version,
      String visibility,
      String state,
      Instant publishedAt,
      String contentHash,
      int executionOrder,
      String clonedFromSkillKey,
      Integer clonedFromVersion,
      boolean isAuditFlagged) {

    /** @param paramSkillKey clave de la skill.
     * @param paramName nombre visible.
     * @param paramDescription descripción.
     * @param paramToolType tipo de herramienta.
     * @param paramSystemInstruction instrucción de sistema.
     * @param paramEnabledByDefault activo por defecto. */
    public EvaluatorSkill(
        String paramSkillKey,
        String paramName,
        String paramDescription,
        String paramToolType,
        String paramSystemInstruction,
        boolean paramEnabledByDefault) {
      this(
          paramSkillKey,
          paramName,
          paramDescription,
          paramToolType,
          paramSystemInstruction,
          paramEnabledByDefault,
          null,
          1,
          VISIBILITY_PUBLIC,
          STATE_AVAILABLE,
          null,
          "",
          0,
          null,
          null,
          false);
    }
  }

  // Skill del evaluador con su estado de activación en un curso.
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
      int executionOrder) {

    /** @param paramSkillKey clave de la skill.
     * @param paramName nombre visible.
     * @param paramDescription descripción.
     * @param paramToolType tipo de herramienta.
     * @param paramSystemInstruction instrucción de sistema.
     * @param paramIsActive activo en curso. */
    public CourseSkillView(
        String paramSkillKey,
        String paramName,
        String paramDescription,
        String paramToolType,
        String paramSystemInstruction,
        boolean paramIsActive) {
      this(
          paramSkillKey,
          paramName,
          paramDescription,
          paramToolType,
          paramSystemInstruction,
          paramIsActive,
          null,
          1,
          VISIBILITY_PUBLIC,
          STATE_AVAILABLE,
          null,
          "",
          0);
    }
  }

  // Skill marcada como favorita por un usuario.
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

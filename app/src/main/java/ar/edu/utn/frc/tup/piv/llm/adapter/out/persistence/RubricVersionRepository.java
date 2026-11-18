package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.Anchors;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.DimensionCustomInput;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EffectiveRubricConfigurationPort;
import ar.edu.utn.frc.tup.piv.llm.application.model.ChallengeOverlayRow;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ChallengeRubricOverlayPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RubricVersionManagementPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.DimensionInput;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.RubricInput;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.RubricVersion;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Dimension;
import ar.edu.utn.frc.tup.piv.llm.domain.RubricValidator.DimensionDefinition;
import ar.edu.utn.frc.tup.piv.llm.domain.rules.NameKey;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Persistence boundary for course-scoped rubric versions. */
@Repository
public class RubricVersionRepository
    implements EffectiveRubricConfigurationPort, ChallengeRubricOverlayPort,
        RubricVersionManagementPort {
  /** Columna `family_id` de `rubric_version_v2`. */
  private static final String COL_FAMILY_ID = "family_id";
  /** Columna `version_no` de `rubric_version_v2`. */
  private static final String COL_VERSION_NO = "version_no";
  /** Columna `name` de `rubric_version_v2`. */
  private static final String COL_NAME = "name";
  /** Columna `state` de `rubric_version_v2`. */
  private static final String COL_STATE = "state";
  /** Columna `revision` de `rubric_version_v2`. */
  private static final String COL_REVISION = "revision";
  /** Columna `template_origin_version_id` de `rubric_version_v2`. */
  private static final String COL_TEMPLATE_ORIGIN_VERSION_ID = "template_origin_version_id";
  /** Estado de una versión de rúbrica en borrador. */
  private static final String STATE_DRAFT = "DRAFT";
  /** Clase de rúbrica modular/custom. */
  private static final String KIND_MODULAR_CUSTOM = "MODULAR_CUSTOM";
  /** Corrida {@code r} que impide dar de baja su rúbrica o sus casos: en
   * curso, activa en el curso o asignada a un desafío. */
  private static final String RUN_IN_USE = "r.state in ('QUEUED', 'RUNNING')"
      + " or exists (select 1 from llm.active_calibrations a where a.calibration_run_id = r.id)"
      + " or exists (select 1 from llm.challenge_calibration_assignments c"
      + " where c.calibration_run_id = r.id)";
  /** Instrucciones docentes que la versión siguiente hereda de la publicada:
   * solo el prompt del docente. El detallado aprobado describe las dimensiones
   * de la versión anterior y, si se copiara, taparía lo que el docente edite en
   * la nueva (se lee {@code coalesce(detailed_prompt, user_prompt)}): se
   * aprueba de nuevo en la versión nueva. */
  private static final String TEACHER_PROMPT_COLUMNS = "user_prompt";

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;

  /** Serializa/deserializa las anclas de dimensión. */
  private final ObjectMapper mapper;

  /**
   * Organización de la llamada: las plantillas institucionales son suyas o de
   *     catálogo.
   */
  private final OrganizationScopeContext organizations;

  /** @param jdbcParam plantilla JDBC del datasource propio del servicio.
   * @param mapperParam serializador de anclas de dimensión.
   * @param organizationsParam organización de la llamada */
  public RubricVersionRepository(JdbcTemplate jdbcParam, ObjectMapper mapperParam,
      OrganizationScopeContext organizationsParam) {
    this.jdbc = jdbcParam;
    this.mapper = mapperParam;
    this.organizations = organizationsParam;
  }

  /** Lista las dimensiones y pesos de un borrador de rúbrica del curso.
   * @param courseId curso propietario de la rúbrica.
   * @param versionId versión en borrador a consultar.
   * @return las dimensiones y sus pesos. */
  @Override
  public List<DimensionDefinition> dimensionsOfDraft(UUID courseId, UUID versionId) {
    return jdbc.query(
        """
select d.dimension_key, d.weight from llm.rubric_dimension_v2 d
join llm.rubric_version_v2 v on v.id = d.rubric_version_id join llm.rubric_families f on f.id = v.family_id
where v.id = ? and f.course_id = ? and f.scope = 'COURSE' and v.state = 'DRAFT' order by d.dimension_key
""",
        (rs, row) ->
            new DimensionDefinition(
                Dimension.valueOf(rs.getString("dimension_key")),
                rs.getObject("weight", BigDecimal.class)),
        versionId,
        courseId);
  }

  /** Indica si hay un Golden Set preparado con la referencia de cada clave.
   * @param rubricVersionId versión de rúbrica de clave libre (bundle, pack).
   * @param dimensionKeys claves que define la rúbrica.
   * @return {@code true} si algún Golden Set preparado tiene casos completos. */
  @Override
  public boolean hasPreparedReferences(UUID rubricVersionId, List<String> dimensionKeys) {
    if (dimensionKeys == null || dimensionKeys.isEmpty()) {
      return false;
    }
    Boolean covered = jdbc.queryForObject(
        """
select exists (
  select 1 from llm.golden_set_versions g
  where g.prepared_for_rubric_version_id = ? and g.deleted_at is null
    and exists (select 1 from llm.golden_set_cases c where c.golden_set_version_id = g.id)
    and not exists (
      select 1 from llm.golden_set_cases c
      where c.golden_set_version_id = g.id
        and exists (
          select 1 from unnest(cast(? as text[])) as required_key(key)
          where not exists (
            select 1 from jsonb_object_keys(case
              when jsonb_typeof(c.reference_scores) = 'object' then c.reference_scores
              else '{}'::jsonb end) actual_key
            where lower(actual_key) = lower(required_key.key)
              and jsonb_typeof(c.reference_scores -> actual_key) = 'number'
              and case when (c.reference_scores ->> actual_key) ~ '^[0-9]+(\\.[0-9]+)?$'
                then (c.reference_scores ->> actual_key)::numeric between 0 and 100
                else false end)))
)
""",
        Boolean.class,
        rubricVersionId,
        dimensionKeys.toArray(String[]::new));
    return Boolean.TRUE.equals(covered);
  }

  /** Publica un borrador de rúbrica del curso.
   * @param courseId curso propietario de la rúbrica.
   * @param versionId versión a publicar.
   * @return {@code true} si se publicó (existía, era del curso y estaba */
  @Override
  public boolean publishDraft(UUID courseId, UUID versionId) {
    return jdbc.update(
            """
update llm.rubric_version_v2 v set state = 'PUBLISHED', published_at = now() from llm.rubric_families f
where v.family_id = f.id and v.id = ? and f.course_id = ? and f.scope = 'COURSE' and v.state = 'DRAFT'
""",
            versionId,
            courseId)
        == 1;
  }

  /** Lista las versiones de rúbrica del curso, con sus dimensiones.
   * @param courseId curso a consultar.
   * @return las versiones del curso, más recientes primero. */
  @Override
  public List<RubricVersion> list(UUID courseId) {
    return jdbc.query(
        """
select v.id, v.family_id, v.version_no, v.name, v.state::text as state, v.revision, v.template_origin_version_id
from llm.rubric_version_v2 v join llm.rubric_families f on f.id = v.family_id
where f.course_id = ? and f.scope = 'COURSE' and f.owner_challenge_id is null order by v.name, v.version_no desc
""",
        (rs, row) ->
            versionRow(
                rs.getObject("id", UUID.class),
                rs.getObject(COL_FAMILY_ID, UUID.class),
                rs.getInt(COL_VERSION_NO),
                rs.getString(COL_NAME),
                rs.getString(COL_STATE),
                rs.getLong(COL_REVISION),
                rs.getObject(COL_TEMPLATE_ORIGIN_VERSION_ID, UUID.class)),
        courseId);
  }

  /** Lista las plantillas institucionales de rúbrica, con sus dimensiones.
   * @return las plantillas, más recientes primero. */
  @Override
  public List<RubricVersion> listTemplates() {
    return jdbc.query(
        """
select v.id, v.family_id, v.version_no, v.name, v.state::text as state, v.revision, v.template_origin_version_id
from llm.rubric_version_v2 v join llm.rubric_families f on f.id = v.family_id
where f.scope = 'PLATFORM' and f.course_id is null and f.deleted_at is null
  and (f.organization_id = ? or f.organization_id is null) order by v.name, v.version_no desc
""",
        (rs, row) ->
            versionRow(
                rs.getObject("id", UUID.class),
                rs.getObject(COL_FAMILY_ID, UUID.class),
                rs.getInt(COL_VERSION_NO),
                rs.getString(COL_NAME),
                rs.getString(COL_STATE),
                rs.getLong(COL_REVISION),
                rs.getObject(COL_TEMPLATE_ORIGIN_VERSION_ID, UUID.class)),
        organizations.organizationFilter());
  }

  /** Busca una plantilla institucional de rúbrica por id.
   * @param versionId plantilla a buscar.
   * @return la plantilla si existe. */
  @Override
  public Optional<RubricVersion> findTemplate(UUID versionId) {
    return jdbc
        .query(
            """
select v.id, v.family_id, v.version_no, v.name, v.state::text as state, v.revision, v.template_origin_version_id
from llm.rubric_version_v2 v join llm.rubric_families f on f.id = v.family_id
where f.scope = 'PLATFORM' and f.course_id is null and v.id = ?
  and (f.organization_id = ? or f.organization_id is null)
""",
            (rs, row) ->
                versionRow(
                    rs.getObject("id", UUID.class),
                    rs.getObject(COL_FAMILY_ID, UUID.class),
                    rs.getInt(COL_VERSION_NO),
                    rs.getString(COL_NAME),
                    rs.getString(COL_STATE),
                    rs.getLong(COL_REVISION),
                    rs.getObject(COL_TEMPLATE_ORIGIN_VERSION_ID, UUID.class)),
            versionId,
            organizations.organizationFilter())
        .stream()
        .findFirst();
  }

  /** Crea un borrador de plantilla institucional de rúbrica.
   * @param input nombre y dimensiones de la plantilla.
   * @param actorId usuario que crea la plantilla.
   * @return la plantilla creada. */
  @Override
  public RubricVersion createTemplateDraft(RubricInput input, UUID actorId) {
    UUID familyId = UUID.randomUUID();
    UUID versionId = UUID.randomUUID();
    jdbc.update(
        "insert into llm.rubric_families (id, scope, next_version, created_by_user_id, organization_id)"
            + " values (?, 'PLATFORM', 2, ?, ?)",
        familyId,
        actorId,
        organizations.organizationForWrite());
    jdbc.update(
        "insert into llm.rubric_version_v2 (id, family_id, version_no, name, created_by_user_id)"
            + " values (?, ?, 1, ?, ?)",
        versionId,
        familyId,
        input.name(),
        actorId);
    replaceDimensions(versionId, input.dimensions());
    return versionRow(versionId, familyId, 1, input.name(), STATE_DRAFT, 1, null);
  }

  /** Avanza la revisión de un borrador de plantilla (control de concurrencia
   * optimista).
   * @param versionId plantilla a actualizar.
   * @param expectedRevision revisión esperada actual.
   * @return {@code true} si se avanzó (la revisión coincidía). */
  @Override
  public boolean advanceTemplateRevision(UUID versionId, long expectedRevision) {
    return jdbc.update(
            """
update llm.rubric_version_v2 v set revision = revision + 1 from llm.rubric_families f
where v.family_id = f.id and f.scope = 'PLATFORM' and v.id = ? and v.state = 'DRAFT' and v.revision = ?
  and f.organization_id = ?
""",
            versionId,
            expectedRevision,
            organizations.organizationFilter())
        == 1;
  }

  /** Publica un borrador de plantilla institucional.
   * @param versionId plantilla a publicar.
   * @return {@code true} si se publicó (existía y estaba en borrador). */
  @Override
  public boolean publishTemplateDraft(UUID versionId) {
    return jdbc.update(
            """
update llm.rubric_version_v2 v set state = 'PUBLISHED', published_at = now() from llm.rubric_families f
where v.family_id = f.id and f.scope = 'PLATFORM' and v.id = ? and v.state = 'DRAFT' and f.organization_id = ?
""",
            versionId,
            organizations.organizationFilter())
        == 1;
  }

  /** Crea un nuevo borrador de plantilla a partir de una publicada.
   * @param publishedVersionId plantilla publicada de la que se parte.
   * @param actorId usuario que crea el borrador.
   * @return el nuevo borrador, si la plantilla base existe y está publicada. */
  @Override
  public Optional<RubricVersion> createNextTemplateDraft(UUID publishedVersionId, UUID actorId) {
    var source =
        findTemplate(publishedVersionId).filter(version -> "PUBLISHED".equals(version.state()));
    if (source.isEmpty()) {
      return Optional.empty();
    }
    var current = source.get();
    UUID versionId = UUID.randomUUID();
    UUID familyId = ownFamilyFor(current.familyId(), actorId);
    int version = reserveNextVersion(familyId);
    jdbc.update(
        "insert into llm.rubric_version_v2 (id, family_id, version_no, name, based_on_version_id,"
            + " created_by_user_id) values (?, ?, ?, ?, ?, ?)",
        versionId,
        familyId,
        version,
        current.name(),
        publishedVersionId,
        actorId);
    jdbc.update(
        """
insert into llm.rubric_dimension_v2 (rubric_version_id, dimension_key, label, criterion, anchors, weight)
select ?, dimension_key, label, criterion, anchors, weight from llm.rubric_dimension_v2 where rubric_version_id = ?
""",
        versionId,
        publishedVersionId);
    return Optional.of(
        versionRow(versionId, familyId, version, current.name(), STATE_DRAFT, 1, null));
  }

  /** La familia donde sigue una plantilla: la misma si es de la organización;
   * si es de catálogo (M5), la que la organización ya derivó de ella (de su
   * mismo nombre) o una nueva. Quien llama reserva el número.
   * @param familyId familia de la plantilla base
   * @param actorId usuario que edita
   * @return la familia donde se crea la versión */
  public UUID ownFamilyFor(UUID familyId, UUID actorId) {
    UUID owner = jdbc.queryForObject("select organization_id from llm.rubric_families where id = ?",
        UUID.class, familyId);
    if (owner != null) {
      return familyId;
    }
    UUID organization = organizations.organizationForWrite();
    String name = jdbc.queryForObject("select name from llm.rubric_families where id = ?", String.class, familyId);
    // Dos pedidos simultáneos sobre el mismo catálogo no crean dos familias.
    jdbc.query("select pg_advisory_xact_lock(hashtextextended(?, 0))", rs -> { },
        "rubric-family-from-catalog:" + organization + ":" + name);
    List<UUID> derived = jdbc.queryForList(
        "select id from llm.rubric_families where scope = 'PLATFORM' and course_id is null"
            + " and deleted_at is null and organization_id = ? and name = ? order by id limit 1",
        UUID.class, organization, name);
    if (!derived.isEmpty()) {
      return derived.get(0);
    }
    UUID own = UUID.randomUUID();
    jdbc.update("insert into llm.rubric_families (id, scope, name, next_version, created_by_user_id,"
        + " organization_id) values (?, 'PLATFORM', ?, 1, ?, ?)", own, name, actorId, organization);
    return own;
  }

  /** Reserves the next free version number of a rubric family. It reconciles
   * the counter with the versions that already exist, because a draft may have
   * been numbered without advancing it, and locks the family row so two
   * concurrent requests cannot reserve the same number.
   * @param familyId rubric family.
   * @return the reserved version number. */
  public int reserveNextVersion(UUID familyId) {
    Integer version = jdbc.queryForObject(
        "update llm.rubric_families f set next_version = greatest(f.next_version,"
            + " coalesce((select max(v.version_no) from llm.rubric_version_v2 v where v.family_id = f.id), 0)"
            + " + 1) + 1 where f.id = ? returning next_version - 1",
        Integer.class, familyId);
    if (version == null) {
      throw new IllegalStateException("The rubric family no longer exists");
    }
    return version;
  }

  /** Busca una versión de rúbrica del curso por id.
   * @param courseId curso propietario de la rúbrica.
   * @param versionId versión a buscar.
   * @return la versión si existe y es del curso. */
  @Override
  public Optional<RubricVersion> find(UUID courseId, UUID versionId) {
    return jdbc
        .query(
            """
select v.id, v.family_id, v.version_no, v.name, v.state::text as state, v.revision, v.template_origin_version_id
from llm.rubric_version_v2 v join llm.rubric_families f on f.id = v.family_id
where f.course_id = ? and f.scope = 'COURSE' and v.id = ?
""",
            (rs, row) ->
                versionRow(
                    rs.getObject("id", UUID.class),
                    rs.getObject(COL_FAMILY_ID, UUID.class),
                    rs.getInt(COL_VERSION_NO),
                    rs.getString(COL_NAME),
                    rs.getString(COL_STATE),
                    rs.getLong(COL_REVISION),
                    rs.getObject(COL_TEMPLATE_ORIGIN_VERSION_ID, UUID.class)),
            courseId,
            versionId)
        .stream()
        .findFirst();
  }

  /** Crea un borrador de rúbrica del curso a partir de una plantilla.
   * @param courseId curso propietario del borrador.
   * @param templateVersionId plantilla institucional publicada
   * @param name nombre de la nueva rúbrica.
   * @param actorId usuario que crea el borrador.
   * @return el borrador creado, si la plantilla existe y está publicada. */
  @Override
  public Optional<RubricVersion> createDraftFromPublishedTemplate(
      UUID courseId, UUID templateVersionId, String name, UUID actorId) {
    var template =
        jdbc.query(
            """
select v.id from llm.rubric_version_v2 v join llm.rubric_families f on f.id = v.family_id
where v.id = ? and v.state = 'PUBLISHED' and f.scope = 'PLATFORM' and f.course_id is null
  and (f.organization_id = ? or f.organization_id is null)
""",
            (rs, row) -> rs.getObject("id", UUID.class),
            templateVersionId,
            organizations.organizationFilter());
    if (template.isEmpty()) {
      return Optional.empty();
    }
    var source = template.getFirst();
    UUID familyId = UUID.randomUUID();
    UUID versionId = UUID.randomUUID();
    jdbc.update(
        "insert into llm.rubric_families (id, scope, course_id, next_version, created_by_user_id)"
            + " values (?, 'COURSE', ?, 2, ?)",
        familyId,
        courseId,
        actorId);
    jdbc.update(
        "insert into llm.rubric_version_v2 (id, family_id, version_no, name,"
            + " template_origin_version_id, created_by_user_id) values (?, ?, 1, ?, ?, ?)",
        versionId,
        familyId,
        name,
        source,
        actorId);
    jdbc.update(
        """
insert into llm.rubric_dimension_v2 (rubric_version_id, dimension_key, label, criterion, anchors, weight)
select ?, dimension_key, label, criterion, anchors, weight from llm.rubric_dimension_v2 where rubric_version_id = ?
""",
        versionId,
        source);
    return Optional.of(versionRow(versionId, familyId, 1, name, STATE_DRAFT, 1, source));
  }

  /** Copies only a published version, reserves the family sequence atomically,
   * and returns a mutable draft.
   * @param courseId curso propietario de la rúbrica.
   * @param publishedVersionId versión publicada de la que se parte.
   * @param actorId usuario que crea el borrador.
   * @return el nuevo borrador, si la versión base existe, está publicada */
  @Override
  public Optional<RubricVersion> createNextDraft(
      UUID courseId, UUID publishedVersionId, UUID actorId) {
    var reservation =
        jdbc.query(
            """
            update llm.rubric_families f set next_version = f.next_version + 1
            from llm.rubric_version_v2 source
            where source.family_id = f.id and source.id = ? and source.state = 'PUBLISHED'
              and f.course_id = ? and f.scope = 'COURSE'
            returning f.id, f.next_version - 1 as version_no
            """,
            (rs, row) -> new FamilyVersion(rs.getObject("id", UUID.class), rs.getInt(COL_VERSION_NO)),
            publishedVersionId,
            courseId);
    if (reservation.isEmpty()) {
      return Optional.empty();
    }
    FamilyVersion family = reservation.getFirst();
    UUID newVersionId = UUID.randomUUID();
    var source = find(courseId, publishedVersionId).orElseThrow();
    jdbc.update(
        "insert into llm.rubric_version_v2 (id, family_id, version_no, name, based_on_version_id,"
            + " created_by_user_id, " + TEACHER_PROMPT_COLUMNS + ") select ?, ?, ?, ?, ?, ?, "
            + TEACHER_PROMPT_COLUMNS + " from llm.rubric_version_v2 where id = ?",
        newVersionId,
        family.id(),
        family.version(),
        source.name(),
        publishedVersionId,
        actorId,
        publishedVersionId);
    jdbc.update(
        """
insert into llm.rubric_dimension_v2 (rubric_version_id, dimension_key, label, criterion, anchors, weight)
select ?, dimension_key, label, criterion, anchors, weight
from llm.rubric_dimension_v2 where rubric_version_id = ?
""",
        newVersionId,
        publishedVersionId);
    return Optional.of(
        versionRow(newVersionId, family.id(), family.version(), source.name(), STATE_DRAFT, 1, null));
  }

  /** Avanza la revisión de un borrador de rúbrica del curso (control de
   * concurrencia optimista).
   * @param courseId curso propietario de la rúbrica.
   * @param versionId versión a actualizar.
   * @param expectedRevision revisión esperada actual.
   * @return {@code true} si se avanzó (la revisión coincidía). */
  @Override
  public boolean advanceRevision(UUID courseId, UUID versionId, long expectedRevision) {
    return jdbc.update(
            """
update llm.rubric_version_v2 v set revision = revision + 1 from llm.rubric_families f
where v.family_id = f.id and f.course_id = ? and f.scope = 'COURSE' and v.id = ? and v.state = 'DRAFT' and v.revision = ?
""",
            courseId,
            versionId,
            expectedRevision)
        == 1;
  }

  /** Actualiza el nombre de un borrador de rúbrica del curso.
   * @param courseId curso propietario de la rúbrica.
   * @param versionId versión a actualizar.
   * @param name nuevo nombre. */
  @Override
  public void updateVersionName(UUID courseId, UUID versionId, String name) {
    jdbc.update(
        """
update llm.rubric_version_v2 v set name = ? from llm.rubric_families f
where v.family_id = f.id and v.id = ? and f.course_id = ? and f.scope = 'COURSE' and v.state = 'DRAFT'
""",
        name,
        versionId,
        courseId);
  }

  /** Actualiza el nombre de un borrador de plantilla institucional.
   * @param versionId plantilla a actualizar.
   * @param name nuevo nombre. */
  @Override
  public void updateTemplateVersionName(UUID versionId, String name) {
    jdbc.update(
        """
        update llm.rubric_version_v2 v set name = ? from llm.rubric_families f
        where v.family_id = f.id and v.id = ? and f.scope = 'PLATFORM' and v.state = 'DRAFT'
          and f.organization_id = ?
        """,
        name,
        versionId,
        organizations.organizationFilter());
  }

  /** Reemplaza las dimensiones estándar de una versión de rúbrica.
   * @param versionId versión cuyas dimensiones se reemplazan.
   * @param dimensions nuevas dimensiones. */
  @Override
  public void replaceDimensions(UUID versionId, List<DimensionInput> dimensions) {
    jdbc.update("delete from llm.rubric_dimension_v2 where rubric_version_id = ?", versionId);
    for (var dimension : dimensions) {
      jdbc.update(
          """
insert into llm.rubric_dimension_v2 (rubric_version_id, dimension_key, label, criterion, anchors, weight)
values (?, ?, ?, ?, cast(? as jsonb), ?)
""",
          versionId,
          dimension.key().name(),
          dimension.label(),
          dimension.criterion(),
          serialize(anchorsOrNone(dimension.anchors())),
          dimension.weight());
    }
  }

  /** Pesos + evaluator_prompt de las 5 dimensiones de una versión de rúbrica —
   * la calibración siempre referencia una versión ya PUBLICADA (constraint FK),
   * así que a diferencia de {@link #dimensionsOfDraft} esto no filtra por curso
   * ni por estado DRAFT.
   * @param rubricVersionId versión de rúbrica publicada a consultar.
   * @return las dimensiones y pesos de la versión. */
  @Override
  public List<DimensionInput> weightsAndPrompts(UUID rubricVersionId) {
    return dimensions(rubricVersionId);
  }

  /** Obtiene las dimensiones efectivas de una versión según su rubric_kind.
   * Si es DEFAULT_INSTITUTIONAL usa dimensions() o weightsAndPrompts().
   * @param rubricVersionId versión de rúbrica a resolver
   * @return dimensiones efectivas de la rúbrica */
  @Override
  public List<DimensionCustomInput> effectiveDimensions(UUID rubricVersionId) {
    String kind = rubricKindOf(rubricVersionId);
    if (KIND_MODULAR_CUSTOM.equalsIgnoreCase(kind)) {
      return challengeCustomDimensions(rubricVersionId);
    }
    var institutional = weightsAndPrompts(rubricVersionId);
    return institutional.stream()
        .map(
            d ->
                new DimensionCustomInput(
                    d.key().name().toLowerCase(java.util.Locale.ROOT),
                    d.label(),
                    d.criterion(),
                    d.anchors(),
                    d.weight()))
        .toList();
  }

  // === Métodos para overlays de desafío (Parte A) ===

  /** Lista todas las versiones de overlay para un desafío específico.
   * @param courseId curso propietario del desafío.
   * @param challengeId desafío a consultar.
   * @return las versiones de overlay del desafío, más recientes primero. */
  @Override
  public List<RubricVersion> listByChallenge(UUID courseId, UUID challengeId) {
    return jdbc.query(
        """
select v.id, v.family_id, v.version_no, v.name, v.state::text as state, v.revision, v.template_origin_version_id
from llm.rubric_version_v2 v
join llm.rubric_families f on f.id = v.family_id
where f.course_id = ? and f.challenge_id = ? and f.scope = 'CHALLENGE'
order by v.version_no desc
""",
        (rs, row) ->
            versionRow(
                rs.getObject("id", UUID.class),
                rs.getObject(COL_FAMILY_ID, UUID.class),
                rs.getInt(COL_VERSION_NO),
                rs.getString(COL_NAME),
                rs.getString(COL_STATE),
                rs.getLong(COL_REVISION),
                rs.getObject(COL_TEMPLATE_ORIGIN_VERSION_ID, UUID.class)),
        courseId,
        challengeId);
  }

  /** Lista todos los overlays (scope CHALLENGE) del curso, con su challenge_id.
   * @param courseId curso a consultar.
   * @return los overlays del curso, agrupables por desafío. */
  public List<ChallengeRow> listOverlaysByCourse(UUID courseId) {
    return jdbc.query(
        """
select v.id, v.family_id, v.version_no, v.name, v.state::text as state, v.revision, v.template_origin_version_id,
       f.challenge_id
from llm.rubric_version_v2 v
join llm.rubric_families f on f.id = v.family_id
where f.course_id = ? and f.scope = 'CHALLENGE'
order by f.challenge_id, v.version_no desc
""",
        (rs, row) ->
            new ChallengeRow(
                rs.getObject("challenge_id", UUID.class),
                versionRow(
                    rs.getObject("id", UUID.class),
                    rs.getObject(COL_FAMILY_ID, UUID.class),
                    rs.getInt(COL_VERSION_NO),
                    rs.getString(COL_NAME),
                    rs.getString(COL_STATE),
                    rs.getLong(COL_REVISION),
                    rs.getObject(COL_TEMPLATE_ORIGIN_VERSION_ID, UUID.class))),
        courseId);
  }

  /** Lists active challenge overlays belonging to a course.
   * @param courseId owning course
   * @return challenge identifiers paired with active overlays */
  @Override
  public List<ChallengeOverlayRow> findOverlaysByCourse(UUID courseId) {
    return listOverlaysByCourse(courseId).stream()
        .map(row -> new ChallengeOverlayRow(row.challengeId(), row.version()))
        .toList();
  }

  /** @param challengeId desafío propietario del overlay.
   * @param version versión de overlay. */
  public record ChallengeRow(UUID challengeId, RubricVersion version) { }

  /** Busca una versión específica de overlay para un desafío.
   * @param courseId curso propietario del desafío.
   * @param challengeId desafío al que pertenece el overlay.
   * @param versionId versión del overlay a buscar.
   * @return la versión si existe. */
  @Override
  public Optional<RubricVersion> findChallenge(UUID courseId, UUID challengeId, UUID versionId) {
    return jdbc
        .query(
            """
select v.id, v.family_id, v.version_no, v.name, v.state::text as state, v.revision, v.template_origin_version_id
from llm.rubric_version_v2 v
join llm.rubric_families f on f.id = v.family_id
where f.course_id = ? and f.challenge_id = ? and f.scope = 'CHALLENGE' and v.id = ?
""",
            (rs, row) ->
                versionRow(
                    rs.getObject("id", UUID.class),
                    rs.getObject(COL_FAMILY_ID, UUID.class),
                    rs.getInt(COL_VERSION_NO),
                    rs.getString(COL_NAME),
                    rs.getString(COL_STATE),
                    rs.getLong(COL_REVISION),
                    rs.getObject(COL_TEMPLATE_ORIGIN_VERSION_ID, UUID.class)),
            courseId,
            challengeId,
            versionId)
        .stream()
        .findFirst();
  }

  /** @param courseId curso propietario del desafío.
   * @param challengeId desafío al que se asocia el overlay.
   * @param name nombre del overlay.
   * @param baselineVersionId versión de rúbrica sobre la que se basa
   * @param actorId usuario que crea el borrador.
   * @return el borrador creado. */
  @Override
  public Optional<RubricVersion> createDraftForChallenge(
      UUID courseId, UUID challengeId, String name, UUID baselineVersionId, UUID actorId) {
    UUID familyId = UUID.randomUUID();
    UUID versionId = UUID.randomUUID();

    // Crear la familia con scope CHALLENGE
    jdbc.update(
        """
insert into llm.rubric_families (id, scope, course_id, challenge_id, next_version, created_by_user_id)
values (?, 'CHALLENGE', ?, ?, 2, ?)
""",
        familyId,
        courseId,
        challengeId,
        actorId);

    // Overlay nuevo: rubric_kind MODULAR_CUSTOM con su baseline_version_id.
    jdbc.update(
        """
insert into llm.rubric_version_v2 (id, family_id, version_no, name, rubric_kind, user_prompt,
    baseline_version_id, created_by_user_id)
values (?, ?, 1, ?, 'MODULAR_CUSTOM', '', ?, ?)
""",
        versionId,
        familyId,
        name,
        baselineVersionId,
        actorId);

    return jdbc
        .query(
            """
select v.id, v.family_id, v.version_no, v.name, v.state::text as state, v.revision, v.template_origin_version_id
from llm.rubric_version_v2 v where v.id = ?
""",
            (rs, row) ->
                versionRow(
                    rs.getObject("id", UUID.class),
                    rs.getObject(COL_FAMILY_ID, UUID.class),
                    rs.getInt(COL_VERSION_NO),
                    rs.getString(COL_NAME),
                    rs.getString(COL_STATE),
                    rs.getLong(COL_REVISION),
                    rs.getObject(COL_TEMPLATE_ORIGIN_VERSION_ID, UUID.class)),
            versionId)
        .stream()
        .findFirst();
  }

  /** Avanza la revisión de un overlay (optimistic locking).
   * @param courseId curso propietario del desafío.
   * @param challengeId desafío al que pertenece el overlay.
   * @param versionId versión del overlay a actualizar.
   * @param expectedRevision revisión esperada actual.
   * @return {@code true} si se avanzó (la revisión coincidía). */
  @Override
  public boolean advanceChallengeRevision(
      UUID courseId, UUID challengeId, UUID versionId, long expectedRevision) {
    return jdbc.update(
            """
update llm.rubric_version_v2 v
set revision = revision + 1
from llm.rubric_families f
where v.family_id = f.id and f.course_id = ? and f.challenge_id = ? and f.scope = 'CHALLENGE'
  and v.id = ? and v.state = 'DRAFT' and v.revision = ?
""",
            courseId,
            challengeId,
            versionId,
            expectedRevision)
        == 1;
  }

  /** Actualiza el nombre de una versión de overlay.
   * @param courseId curso propietario del desafío.
   * @param challengeId desafío al que pertenece el overlay.
   * @param versionId versión del overlay a actualizar.
   * @param name nuevo nombre. */
  @Override
  public void updateChallengeVersionName(
      UUID courseId, UUID challengeId, UUID versionId, String name) {
    jdbc.update(
        """
update llm.rubric_version_v2 v
set name = ?
from llm.rubric_families f
where v.family_id = f.id and f.course_id = ? and f.challenge_id = ? and f.scope = 'CHALLENGE'
  and v.id = ? and v.state = 'DRAFT'
""",
        name,
        courseId,
        challengeId,
        versionId);
  }

  /** Actualiza el user_prompt de una versión de overlay.
   * @param courseId curso propietario del desafío.
   * @param challengeId desafío al que pertenece el overlay.
   * @param versionId versión del overlay a actualizar.
   * @param userPrompt nuevo prompt de usuario. */
  @Override
  public void updateChallengePrompt(
      UUID courseId, UUID challengeId, UUID versionId, String userPrompt) {
    jdbc.update(
        """
update llm.rubric_version_v2 v
set user_prompt = ?
from llm.rubric_families f
where v.family_id = f.id and f.course_id = ? and f.challenge_id = ? and f.scope = 'CHALLENGE'
  and v.id = ? and v.state = 'DRAFT'
""",
        userPrompt,
        courseId,
        challengeId,
        versionId);
  }

  /** Reemplaza las dimensiones custom de un overlay.
   * @param versionId versión del overlay cuyas dimensiones se reemplazan.
   * @param dimensions nuevas dimensiones, en el orden en que deben */
  @Override
  public void replaceChallengeCustomDimensions(
      UUID versionId, List<DimensionCustomInput> dimensions) {
    jdbc.update("delete from llm.rubric_custom_dimensions where rubric_version_id = ?", versionId);
    for (int i = 0; i < dimensions.size(); i++) {
      var dimension = dimensions.get(i);
      jdbc.update(
          """
          insert into llm.rubric_custom_dimensions
              (rubric_version_id, dimension_key, label, criterion, anchors, weight, display_order)
          values (?, ?, ?, ?, cast(? as jsonb), ?, ?)
          """,
          versionId,
          dimension.key(),
          dimension.label(),
          dimension.criterion(),
          serialize(anchorsOrNone(dimension.anchors())),
          dimension.weight(),
          i);
    }
  }

  /** Publica un borrador de overlay.
   * @param courseId curso propietario del desafío.
   * @param challengeId desafío al que pertenece el overlay.
   * @param versionId versión del overlay a publicar.
   * @return {@code true} si se publicó (existía, era del desafío y estaba */
  @Override
  public boolean publishChallengeDraft(UUID courseId, UUID challengeId, UUID versionId) {
    return jdbc.update(
            """
update llm.rubric_version_v2 v
set state = 'PUBLISHED', published_at = now()
from llm.rubric_families f
where v.family_id = f.id and f.course_id = ? and f.challenge_id = ? and f.scope = 'CHALLENGE'
  and v.id = ? and v.state = 'DRAFT'
""",
            courseId,
            challengeId,
            versionId)
        == 1;
  }

  /** Crea una nueva versión de overlay basada en una versión publicada.
   * @param courseId curso propietario del desafío.
   * @param challengeId desafío al que pertenece el overlay.
   * @param publishedVersionId versión publicada de la que se parte.
   * @param actorId usuario que crea el borrador.
   * @return el nuevo borrador, si la versión base existe y está publicada. */
  @Override
  public Optional<RubricVersion> createNextChallengeDraft(
      UUID courseId, UUID challengeId, UUID publishedVersionId, UUID actorId) {
    var published = findChallenge(courseId, challengeId, publishedVersionId);
    if (published.isEmpty() || !"PUBLISHED".equals(published.get().state())) {
      return Optional.empty();
    }

    UUID familyId = published.get().familyId();
    int nextVersion =
        jdbc.queryForObject(
            """
            select coalesce(max(version_no), 0) + 1
            from llm.rubric_version_v2 where family_id = ?
            """,
            Integer.class,
            familyId);

    UUID newVersionId = UUID.randomUUID();
    UUID baseline = baselineVersionIdOf(publishedVersionId);

    // Crear la nueva versión
    jdbc.update(
        """
insert into llm.rubric_version_v2 (id, family_id, version_no, name, rubric_kind,
    baseline_version_id, based_on_version_id, created_by_user_id, %1$s)
select ?, ?, ?, ?, 'MODULAR_CUSTOM', ?, ?, ?, %1$s from llm.rubric_version_v2 where id = ?
""".formatted(TEACHER_PROMPT_COLUMNS),
        newVersionId,
        familyId,
        nextVersion,
        published.get().name(),
        baseline,
        publishedVersionId,
        actorId,
        publishedVersionId);

    // Copiar las dimensiones custom de la versión publicada
    jdbc.update(
        """
        insert into llm.rubric_custom_dimensions
            (rubric_version_id, dimension_key, label, criterion, anchors, weight, display_order)
        select ?, dimension_key, label, criterion, anchors, weight, display_order
        from llm.rubric_custom_dimensions
        where rubric_version_id = ?
        """,
        newVersionId,
        publishedVersionId);

    return jdbc
        .query(
            """
select v.id, v.family_id, v.version_no, v.name, v.state::text as state, v.revision, v.template_origin_version_id
from llm.rubric_version_v2 v where v.id = ?
""",
            (rs, row) ->
                versionRow(
                    rs.getObject("id", UUID.class),
                    rs.getObject(COL_FAMILY_ID, UUID.class),
                    rs.getInt(COL_VERSION_NO),
                    rs.getString(COL_NAME),
                    rs.getString(COL_STATE),
                    rs.getLong(COL_REVISION),
                    rs.getObject(COL_TEMPLATE_ORIGIN_VERSION_ID, UUID.class)),
            newVersionId)
        .stream()
        .findFirst();
  }

  /** Obtiene las dimensiones custom de una versión de overlay.
   * @param versionId versión del overlay a consultar.
   * @return las dimensiones custom, en orden de despliegue. */
  @Override
  public List<DimensionCustomInput> challengeCustomDimensions(UUID versionId) {
    return jdbc.query(
        """
        select dimension_key, label, criterion, anchors::text as anchors, weight
        from llm.rubric_custom_dimensions
        where rubric_version_id = ?
        order by display_order
""",
        (rs, row) ->
            new DimensionCustomInput(
                rs.getString("dimension_key"),
                rs.getString("label"),
                rs.getString("criterion"),
                deserialize(rs.getString("anchors")),
                rs.getObject("weight", BigDecimal.class)),
        versionId);
  }

  /**
   * Lista los packs modulares activos de un curso.
   * @param courseId curso propietario
   * @return versiones de packs activas
   */
  public List<CoursePackVersion> listCoursePacks(UUID courseId) {
    return jdbc.query(
        """
        select v.id, v.family_id, v.version_no, v.name, v.state::text as state, v.revision
        from llm.rubric_version_v2 v join llm.rubric_families f on f.id = v.family_id
        where f.course_id = ? and f.scope = 'COURSE' and f.deleted_at is null
          and f.owner_challenge_id is null and v.rubric_kind = 'MODULAR_CUSTOM'
        order by v.name, v.version_no desc
        """,
        (rs, row) -> coursePackRow(rs), courseId);
  }

  /** Deja la familia del pack como rúbrica propia de un desafío (KD6): sigue
   * siendo de alcance COURSE, pero no aparece en la lista de rúbricas del curso.
   * @param courseId curso propietario
   * @param versionId versión del pack recién creado
   * @param challengeId desafío dueño de la rúbrica
   * @return true si la familia quedó marcada */
  public boolean ownCoursePackByChallenge(UUID courseId, UUID versionId, UUID challengeId) {
    return jdbc.update(
        "update llm.rubric_families set owner_challenge_id = ? where scope = 'COURSE' and course_id = ?"
            + " and id = (select family_id from llm.rubric_version_v2 where id = ?)",
        challengeId, courseId, versionId) == 1;
  }

  /** Indica si el curso ya tiene una familia de pack activa con ese nombre. Usa
   * las mismas condiciones del índice único de familias del curso, así que el
   * nombre vigente es el de la familia y no el de sus versiones viejas.
   * @param courseId curso propietario
   * @param name nombre pedido
   * @return true si ya existe una familia activa con ese nombre */
  public boolean courseFamilyNameTaken(UUID courseId, String name) {
    return courseFamilyNameTaken(courseId, name, null);
  }

  /** Como {@link #courseFamilyNameTaken(UUID, String)} pero ignora una familia,
   * para renombrar. Compara con {@link NameKey}.
   * @param courseId curso propietario
   * @param name nombre pedido
   * @param excludeFamilyId familia que se renombra; null si es un alta
   * @return true si otra familia activa del curso ya usa ese nombre */
  public boolean courseFamilyNameTaken(UUID courseId, String name, UUID excludeFamilyId) {
    jdbc.query("select pg_advisory_xact_lock(hashtextextended(?, 0))", rs -> { },
        "course-rubric:" + courseId + ":" + NameKey.of(name));
    List<String> names = jdbc.query(
        """
        select name from llm.rubric_families
        where course_id = ? and scope = 'COURSE' and deleted_at is null
          and (cast(? as uuid) is null or id <> cast(? as uuid))
        """,
        (rs, row) -> rs.getString("name"), courseId, excludeFamilyId, excludeFamilyId);
    return NameKey.anyMatches(names, name);
  }

  private void requireFreeCourseFamilyName(UUID courseId, String name, UUID excludeFamilyId) {
    if (courseFamilyNameTaken(courseId, name, excludeFamilyId)) {
      throw new CodedException(CatalogCodes.LLM_RUBRIC_NAME_TAKEN,
          "Ya hay una rúbrica del curso con ese nombre", java.util.Map.<String, Object>of("name", name));
    }
  }

  /**
   * Busca un pack modular activo dentro de su curso.
   * @param courseId curso propietario
   * @param versionId versión a localizar
   * @return pack si pertenece al curso y permanece activo
   */
  public Optional<CoursePackVersion> findCoursePack(UUID courseId, UUID versionId) {
    return jdbc.query(
        """
        select v.id, v.family_id, v.version_no, v.name, v.state::text as state, v.revision
        from llm.rubric_version_v2 v join llm.rubric_families f on f.id = v.family_id
        where f.course_id = ? and f.scope = 'COURSE' and f.deleted_at is null and v.id = ?
          and v.rubric_kind = 'MODULAR_CUSTOM'
        """,
        (rs, row) -> coursePackRow(rs), courseId, versionId).stream().findFirst();
  }

  /** Crea una familia de pack modular y su primer borrador.
   * @param courseId curso propietario
   * @param name nombre visible
   * @param dimensions dimensiones iniciales
   * @param actorId docente creador
   * @return versión inicial en borrador */
  public CoursePackVersion createCoursePack(
      UUID courseId, String name, List<DimensionCustomInput> dimensions, UUID actorId) {
    requireFreeCourseFamilyName(courseId, name, null);
    UUID familyId = UUID.randomUUID();
    UUID versionId = UUID.randomUUID();
    UniqueNameInsert.run(() -> jdbc.update(
        "insert into llm.rubric_families (id, scope, course_id, name, next_version, created_by_user_id)"
            + " values (?, 'COURSE', ?, ?, 2, ?)", familyId, courseId, name, actorId),
        "rubric_families_course_name_active_unique", CatalogCodes.LLM_RUBRIC_NAME_TAKEN, name);
    jdbc.update(
        """
        insert into llm.rubric_version_v2
          (id, family_id, version_no, name, rubric_kind, user_prompt, created_by_user_id)
        values (?, ?, 1, ?, 'MODULAR_CUSTOM', '', ?)
        """,
        versionId, familyId, name, actorId);
    replaceCoursePackDimensions(versionId, dimensions);
    return new CoursePackVersion(versionId, familyId, 1, name, STATE_DRAFT, 1, dimensions);
  }

  /** @param courseId curso propietario
   * @param versionId versión a actualizar
   * @param revision revisión esperada
   * @param name nombre nuevo
   * @param dimensions dimensiones nuevas
   * @return si actualizó */
  public boolean updateCoursePack(
      UUID courseId, UUID versionId, long revision, String name, List<DimensionCustomInput> dimensions) {
    if (!advanceCoursePackRevision(courseId, versionId, revision)) {
      return false;
    }
    List<UUID> family = jdbc.query("select family_id from llm.rubric_version_v2 where id = ?",
        (rs, row) -> rs.getObject("family_id", UUID.class), versionId);
    if (!family.isEmpty()) {
      requireFreeCourseFamilyName(courseId, name, family.getFirst());
    }
    jdbc.update(
        """
        update llm.rubric_version_v2 v set name = ? from llm.rubric_families f
        where v.family_id = f.id and f.course_id = ? and f.scope = 'COURSE'
          and f.deleted_at is null and v.id = ? and v.state = 'DRAFT'
        """, name, courseId, versionId);
    jdbc.update(
        "update llm.rubric_families set name = ? where id = (select family_id from llm.rubric_version_v2 where id = ?)",
        name, versionId);
    replaceCoursePackDimensions(versionId, dimensions);
    return true;
  }

  private boolean advanceCoursePackRevision(UUID courseId, UUID versionId, long revision) {
    return jdbc.update(
        """
        update llm.rubric_version_v2 v set revision = revision + 1 from llm.rubric_families f
        where v.family_id = f.id and f.course_id = ? and f.scope = 'COURSE' and f.deleted_at is null
          and v.id = ? and v.rubric_kind = 'MODULAR_CUSTOM' and v.state = 'DRAFT' and v.revision = ?
        """, courseId, versionId, revision) == 1;
  }

  /**
   * Publica un borrador modular de curso.
   * @param courseId curso propietario
   * @param versionId versión a publicar
   * @return si la transición de estado ocurrió
   */
  public boolean publishCoursePack(UUID courseId, UUID versionId) {
    return jdbc.update(
        """
        update llm.rubric_version_v2 v set state = 'PUBLISHED', published_at = now()
        from llm.rubric_families f where v.family_id = f.id and f.course_id = ?
          and f.scope = 'COURSE' and f.deleted_at is null and v.id = ?
          and v.rubric_kind = 'MODULAR_CUSTOM' and v.state = 'DRAFT'
        """, courseId, versionId) == 1;
  }

  /** Clona una versión publicada del pack junto con sus dimensiones dinámicas.
   * @param courseId curso propietario
   * @param versionId versión publicada origen
   * @param actorId docente que crea la nueva versión
   * @return nuevo borrador si el origen era publicable */
  public Optional<CoursePackVersion> createNextCoursePack(UUID courseId, UUID versionId, UUID actorId) {
    var source = findCoursePack(courseId, versionId).filter(pack -> "PUBLISHED".equals(pack.state()));
    if (source.isEmpty()) {
      return Optional.empty();
    }
    CoursePackVersion pack = source.get();
    Integer next = jdbc.queryForObject(
        "update llm.rubric_families set next_version = next_version + 1 where id = ? returning next_version - 1",
        Integer.class, pack.familyId());
    UUID nextId = UUID.randomUUID();
    jdbc.update(
        """
        insert into llm.rubric_version_v2
          (id, family_id, version_no, name, rubric_kind, based_on_version_id, created_by_user_id, %1$s)
        select ?, ?, ?, (select name from llm.rubric_families where id = ?), 'MODULAR_CUSTOM', ?, ?, %1$s
        from llm.rubric_version_v2 where id = ?
        """.formatted(TEACHER_PROMPT_COLUMNS),
        nextId, pack.familyId(), next, pack.familyId(), versionId, actorId, versionId);
    jdbc.update(
        """
        insert into llm.rubric_custom_dimensions
          (rubric_version_id, dimension_key, label, criterion, anchors, weight, display_order)
        select ?, dimension_key, label, criterion, anchors, weight, display_order
        from llm.rubric_custom_dimensions where rubric_version_id = ?
        """, nextId, versionId);
    return findCoursePack(courseId, nextId);
  }

  /** Da de baja una familia del curso y los casos de prueba preparados solo
   * para ella. Las versiones, corridas y evaluaciones quedan como estaban.
   * @param courseId curso propietario
   * @param versionId versión perteneciente a la familia
   * @param actorId docente que la da de baja
   * @return false si no es del curso, ya estaba de baja o está en uso */
  public boolean retireCoursePack(UUID courseId, UUID versionId, UUID actorId) {
    boolean retired = jdbc.update(
        """
        update llm.rubric_families f set deleted_at = now(), deleted_by_user_id = ?
        where f.course_id = ? and f.scope = 'COURSE' and f.deleted_at is null
          and f.id = (select family_id from llm.rubric_version_v2 where id = ?)
          and not exists (select 1 from llm.rubric_version_v2 v
            join llm.calibration_runs r on r.rubric_version_id = v.id
            where v.family_id = f.id and (%s))
        """.formatted(RUN_IN_USE), actorId, courseId, versionId) == 1;
    if (retired) {
      // Casos preparados para esta rúbrica que ninguna rúbrica vigente usa:
      // una versión sin rúbrica de preparación mantiene viva a su familia.
      jdbc.update(
          """
          update llm.golden_set_families g set deleted_at = now(), deleted_by_user_id = ?
          where g.course_id = ? and g.scope = 'COURSE' and g.deleted_at is null
            and exists (select 1 from llm.golden_set_versions gv join llm.rubric_version_v2 v
              on v.id = gv.prepared_for_rubric_version_id where gv.family_id = g.id
              and v.family_id = (select family_id from llm.rubric_version_v2 where id = ?))
            and not exists (select 1 from llm.golden_set_versions gv
              left join llm.rubric_version_v2 v on v.id = gv.prepared_for_rubric_version_id
              left join llm.rubric_families f on f.id = v.family_id
              where gv.family_id = g.id
                and (gv.prepared_for_rubric_version_id is null or f.deleted_at is null))
            and not exists (select 1 from llm.golden_set_versions gv join llm.calibration_runs r
              on r.golden_set_version_id = gv.id where gv.family_id = g.id and (%s))
          """.formatted(RUN_IN_USE), actorId, courseId, versionId);
    }
    return retired;
  }

  /** Da de baja una plantilla institucional salvo que la use el perfil
   * institucional o una corrida en curso.
   * @param versionId versión perteneciente a la familia
   * @param actorId administrador que la da de baja
   * @return false si no es plantilla, ya estaba de baja o está en uso */
  @Override
  public boolean retireTemplate(UUID versionId, UUID actorId) {
    return jdbc.update(
        """
        update llm.rubric_families f set deleted_at = now(), deleted_by_user_id = ?
        where f.scope = 'PLATFORM' and f.course_id is null and f.deleted_at is null and f.organization_id = ?
          and f.id = (select family_id from llm.rubric_version_v2 where id = ?)
          and not exists (select 1 from llm.rubric_version_v2 v
            join llm.institutional_calibration_profiles p on p.rubric_version_id = v.id
            where v.family_id = f.id)
          and not exists (select 1 from llm.rubric_version_v2 v
            join llm.calibration_runs r on r.rubric_version_id = v.id
            where v.family_id = f.id and (%s))
        """.formatted(RUN_IN_USE), actorId, organizations.organizationFilter(), versionId) == 1;
  }

  private void replaceCoursePackDimensions(UUID versionId, List<DimensionCustomInput> dimensions) {
    replaceChallengeCustomDimensions(versionId, dimensions);
  }

  private CoursePackVersion coursePackRow(java.sql.ResultSet rs) throws java.sql.SQLException {
    UUID id = rs.getObject("id", UUID.class);
    return new CoursePackVersion(id, rs.getObject(COL_FAMILY_ID, UUID.class),
        rs.getInt(COL_VERSION_NO), rs.getString(COL_NAME), rs.getString(COL_STATE),
        rs.getLong(COL_REVISION), challengeCustomDimensions(id));
  }

  public record CoursePackVersion(UUID id, UUID familyId, int version, String name, String state,
      long revision, List<DimensionCustomInput> dimensions) { }

  private RubricVersion versionRow(
      UUID id,
      UUID familyId,
      int version,
      String name,
      String state,
      long revision,
      UUID templateOriginVersionId) {
    return new RubricVersion(
        id, familyId, version, name, state, revision, templateOriginVersionId, dimensions(id));
  }

  /** Public accessor: 5 institutional dimensions of a rubric version (used by
   * EffectiveRubricResolver).
   * @param versionId versión de rúbrica a consultar.
   * @return las dimensiones estándar de la versión. */
  public List<DimensionInput> dimensions(UUID versionId) {
    return jdbc.query(
        "select dimension_key, label, criterion, anchors::text as anchors, weight from"
            + " llm.rubric_dimension_v2 where rubric_version_id = ? order by dimension_key",
        (rs, row) ->
            new DimensionInput(
                Dimension.valueOf(rs.getString("dimension_key")),
                rs.getString("label"),
                rs.getString("criterion"),
                deserialize(rs.getString("anchors")),
                rs.getObject("weight", BigDecimal.class)),
        versionId);
  }

  /** Public accessor: baseline_version_id of a rubric version (puerto de
   * overlays de desafío; también lo usa la publicación de borradores).
   * @param versionId versión a consultar.
   * @return la versión base del overlay, o {@code null} si no tiene/existe */
  @Override
  public UUID baselineVersionIdOf(UUID versionId) {
    return jdbc
        .query(
            "select baseline_version_id from llm.rubric_version_v2 where id = ?",
            (rs, row) -> rs.getObject("baseline_version_id", UUID.class),
            versionId)
        .stream()
        .filter(value -> value != null)
        .findFirst()
        .orElse(null);
  }

  /** Public accessor: rubric_kind of a rubric version.
   * @param versionId versión a consultar.
   * @return el tipo de rúbrica, o "DEFAULT_INSTITUTIONAL" si no existe. */
  @Override
  public String rubricKindOf(UUID versionId) {
    return jdbc
        .query(
            "select rubric_kind from llm.rubric_version_v2 where id = ?",
            (rs, row) -> rs.getString("rubric_kind"),
            versionId)
        .stream()
        .findFirst()
        .orElse("DEFAULT_INSTITUTIONAL");
  }

  /** Public accessor: user_prompt of a rubric version.
   * @param versionId versión a consultar.
   * @return el prompt de usuario, o cadena vacía si no existe. */
  @Override
  public String userPromptOf(UUID versionId) {
    return jdbc
        .query(
            "select user_prompt from llm.rubric_version_v2 where id = ?",
            (rs, row) -> rs.getString("user_prompt"),
            versionId)
        .stream()
        .findFirst()
        .orElse("");
  }

  /** Una dimensión sin anclas se guarda como objeto con niveles nulos: la
   * columna no admite JSON null.
   * @param anchors anclas de la dimensión, o nulo
   * @return las anclas, o anclas vacías si eran nulas */
  private static Anchors anchorsOrNone(Anchors anchors) {
    return anchors == null ? Anchors.none() : anchors;
  }

  private String serialize(Object value) {
    try {
      return mapper.writeValueAsString(value);
    } catch (JsonProcessingException exception) {
      throw new IllegalArgumentException("Anclas inválidas", exception);
    }
  }

  private Anchors deserialize(String value) {
    try {
      return mapper.readValue(value, Anchors.class);
    } catch (JsonProcessingException exception) {
      throw new IllegalStateException("Anclas almacenadas inválidas", exception);
    }
  }

  private record FamilyVersion(UUID id, int version) { }
}

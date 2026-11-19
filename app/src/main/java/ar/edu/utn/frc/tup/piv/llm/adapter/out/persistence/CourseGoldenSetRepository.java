package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.domain.rules.NameKey;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseGoldenSetDetailsPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseGoldenSetMaintenancePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GoldenSetReferencePort;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.BaseGoldenSetVersion;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.CourseGoldenSetVersion;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.CourseGoldenSetView;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetCaseInput;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetCaseSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetDetail;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Creates independent course Golden Sets from immutable platform versions. */
@Repository
public class CourseGoldenSetRepository
    implements CourseGoldenSetDetailsPort, GoldenSetReferencePort,
        CourseGoldenSetMaintenancePort {
  /** Mapper de respaldo para el constructor de compatibilidad sin {@link
   * ObjectMapper} inyectado. */
  private static final ObjectMapper DEFAULT_MAPPER = new ObjectMapper();
  /** Columna `name` de familias/versiones del golden set. */
  private static final String COL_NAME = "name";
  /** Columna de versión del golden set. */
  private static final String COL_VERSION_NO = "version_no";
  /** Columna de estado de la versión. */
  private static final String COL_STATE = "state";
  /** Columna de versión institucional de origen. */
  private static final String COL_BASED_ON_VERSION_ID = "based_on_version_id";
  /** Columna que define el orden de los casos. */
  private static final String COL_CASE_ORDER = "case_order";
  /** Columna `family_id` de las versiones del golden set. */
  private static final String COL_FAMILY_ID = "family_id";
  /** Columna del pack de rúbrica para el que se derivó la versión. */
  private static final String COL_PREPARED_FOR = "prepared_for_rubric_version_id";
  /** Estado de una versión de golden set en borrador. */
  private static final String STATE_DRAFT = "DRAFT";

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;

  /** Deserializa los campos JSON de los casos del golden set. */
  private final ObjectMapper mapper;

  /** @param jdbcParam plantilla JDBC del datasource propio del servicio.
   * @param mapperParam deserializador de campos JSON. */
  @Autowired
  public CourseGoldenSetRepository(JdbcTemplate jdbcParam, ObjectMapper mapperParam) {
    this.jdbc = jdbcParam;
    this.mapper = mapperParam;
  }

  /** Construye el repositorio con un {@link ObjectMapper} propio, para
   * compatibilidad con código que no lo inyecta.
   * @param jdbcParam plantilla JDBC del datasource propio del servicio. */
  public CourseGoldenSetRepository(JdbcTemplate jdbcParam) {
    this(jdbcParam, DEFAULT_MAPPER);
  }

  /** Copia una versión publicada del golden set institucional como el primer
   * borrador del curso.
   * @param courseId curso propietario de la copia.
   * @param baseVersionId versión institucional publicada a copiar.
   * @param actorId usuario que realiza la copia.
   * @return el borrador copiado, si la versión base existe, está publicada */
  public Optional<CourseGoldenSetVersion> copyPublishedPlatformVersion(
      UUID courseId, UUID baseVersionId, UUID actorId) {
    var source =
        jdbc.query(
            """
select v.id, f.name from llm.golden_set_versions v join llm.golden_set_families f on f.id = v.family_id
where v.id = ? and v.state = 'PUBLISHED' and f.scope = 'PLATFORM' and f.course_id is null
  and f.organization_id = (select o.organization_id from llm.course_organizations o where o.course_id = ?)
""",
            (rs, row) -> new Source(rs.getObject("id", UUID.class), rs.getString(COL_NAME)),
            baseVersionId, courseId);
    if (source.isEmpty()) {
      return Optional.empty();
    }
    Source base = source.getFirst();
    requireFreeName(courseId, base.name(), true);
    UUID familyId = UUID.randomUUID();
    UUID versionId = UUID.randomUUID();
    jdbc.update(
        """
insert into llm.golden_set_families (id, scope, course_id, name, next_version, created_by_user_id)
values (?, 'COURSE', ?, ?, 2, ?)
""",
        familyId,
        courseId,
        base.name(),
        actorId);
    jdbc.update(
        """
insert into llm.golden_set_versions (id, family_id, version_no, based_on_version_id, created_by_user_id)
values (?, ?, 1, ?, ?)
""",
        versionId,
        familyId,
        base.id(),
        actorId);
    jdbc.update(
        """
insert into llm.golden_set_cases
  (golden_set_version_id, case_order, review_state, transcript, challenge_context, safe_metadata,
   author, reference_scores, score_justifications, score_sources, rehearsal_scores, rehearsal_team)
select ?, case_order, review_state, transcript, challenge_context, safe_metadata, author, reference_scores,
score_justifications, score_sources, rehearsal_scores, rehearsal_team
from llm.golden_set_cases where golden_set_version_id = ? order by case_order
""",
        versionId,
        base.id());
    return Optional.of(new CourseGoldenSetVersion(versionId, familyId, 1, STATE_DRAFT, base.id()));
  }

  /**
   * Versiones publicadas del Golden Set base de la organización del curso,
   *     para elegir cuál copiar.
   * @param courseId curso que copia
   * @return versiones base publicadas, por nombre y de la más nueva
   */
  @Override
  public List<BaseGoldenSetVersion> listPublishedPlatformVersions(UUID courseId) {
    return jdbc.query(
        """
select v.id, v.family_id, f.name, v.version_no,
  (select count(*) from llm.golden_set_cases c where c.golden_set_version_id = v.id) as case_count
from llm.golden_set_versions v join llm.golden_set_families f on f.id = v.family_id
where v.state = 'PUBLISHED' and f.scope = 'PLATFORM' and f.course_id is null
  and f.deleted_at is null and v.deleted_at is null
  and f.organization_id = (select o.organization_id from llm.course_organizations o where o.course_id = ?)
  and f.name not in ('DEMO · Golden Set institucional (no certifica)',
    'Golden set de prueba E2E del calibrador (sintético, 16/10)')
order by f.name, v.version_no desc
""",
        (rs, row) ->
            new BaseGoldenSetVersion(
                rs.getObject("id", UUID.class),
                rs.getObject(COL_FAMILY_ID, UUID.class),
                rs.getString(COL_NAME),
                rs.getInt(COL_VERSION_NO),
                rs.getInt("case_count")),
        courseId);
  }

  /** Rechaza un nombre que otro golden set activo del curso ya usa, sin
   * distinguir mayúsculas, acentos ni espacios repetidos.
   * @param courseId curso propietario
   * @param name nombre pedido */
  private void requireFreeName(UUID courseId, String name) {
    requireFreeName(courseId, name, false);
  }

  /** Como {@link #requireFreeName(UUID, String)}; con {@code literalToIndex} el
   * nombre idéntico se deja al índice único, que responde como siempre.
   * @param courseId curso propietario
   * @param name nombre pedido
   * @param literalToIndex true si el idéntico lo resuelve el índice */
  private void requireFreeName(UUID courseId, String name, boolean literalToIndex) {
    jdbc.query("select pg_advisory_xact_lock(hashtextextended(?, 0))", rs -> { },
        "course-golden-set:" + courseId + ":" + NameKey.of(name));
    List<String> names = jdbc.query(
        "select name from llm.golden_set_families where scope = 'COURSE' and course_id = ? and deleted_at is null",
        (rs, row) -> rs.getString(COL_NAME), courseId);
    if (literalToIndex && names.contains(name)) {
      return;
    }
    if (NameKey.anyMatches(names, name)) {
      throw new CodedException(CatalogCodes.LLM_GOLDEN_SET_NAME_TAKEN,
          "Ya existe otro recurso del curso con ese nombre", Map.<String, Object>of("name", name));
    }
  }

  /** Crea un borrador de golden set vacío para el curso.
   * @param courseId curso propietario del golden set.
   * @param name nombre del golden set.
   * @param actorId usuario que crea el borrador.
   * @return el borrador creado. */
  public CourseGoldenSetVersion createDraft(UUID courseId, String name, UUID actorId) {
    requireFreeName(courseId, name);
    UUID familyId = UUID.randomUUID();
    UUID versionId = UUID.randomUUID();
    UniqueNameInsert.run(() -> jdbc.update(
        """
insert into llm.golden_set_families (id, scope, course_id, name, next_version, created_by_user_id)
values (?, 'COURSE', ?, ?, 2, ?)
""",
        familyId,
        courseId,
        name,
        actorId), "golden_set_families_course_name_active_unique", CatalogCodes.LLM_GOLDEN_SET_NAME_TAKEN, name);
    jdbc.update(
        """
        insert into llm.golden_set_versions (id, family_id, version_no, state, created_by_user_id)
        values (?, ?, 1, 'DRAFT', ?)
        """,
        versionId,
        familyId,
        actorId);
    return new CourseGoldenSetVersion(versionId, familyId, 1, STATE_DRAFT, null);
  }

  /** Prepara un borrador recién creado para un pack (valida contra sus claves).
   * @param courseId curso propietario.
   * @param versionId borrador de golden set.
   * @param rubricVersionId pack para el que se prepara.
   * @param dimensionKeys claves del pack.
   * @return si el borrador era del curso y seguía en borrador. */
  @Override
  public boolean prepareDraft(UUID courseId, UUID versionId, UUID rubricVersionId, List<String> dimensionKeys) {
    return jdbc.update(
        """
update llm.golden_set_versions v set prepared_for_rubric_version_id = ?,
  prepared_dimension_keys = cast(? as text[]), prepared_at = now()
from llm.golden_set_families f
where v.id = ? and v.state = 'DRAFT' and f.id = v.family_id and f.course_id = ? and f.scope = 'COURSE'
""",
        rubricVersionId,
        toTextArray(dimensionKeys),
        versionId,
        courseId) == 1;
  }

  /** Lista las versiones del golden set del curso, con sus casos.
   * @param courseId curso a consultar.
   * @return las versiones del golden set, más recientes primero. */
  public List<CourseGoldenSetView> list(UUID courseId) {
    return jdbc.query(
        """
select v.id, v.family_id, v.version_no, v.state::text as state, v.based_on_version_id, f.name,
  v.created_at, v.created_by_user_id, v.prepared_for_rubric_version_id, v.prepared_dimension_keys
from llm.golden_set_versions v join llm.golden_set_families f on f.id = v.family_id
where f.scope = 'COURSE' and f.course_id = ? and f.deleted_at is null and v.deleted_at is null order by f.name, v.version_no desc
""",
        (rs, row) ->
            new CourseGoldenSetView(
                rs.getObject("id", UUID.class),
                rs.getObject(COL_FAMILY_ID, UUID.class),
                rs.getString(COL_NAME),
                rs.getInt(COL_VERSION_NO),
                rs.getString(COL_STATE),
                rs.getObject(COL_BASED_ON_VERSION_ID, UUID.class),
                cases(rs.getObject("id", UUID.class)),
                rs.getObject("created_at", OffsetDateTime.class),
                rs.getObject("created_by_user_id", UUID.class),
                rs.getObject(COL_PREPARED_FOR, UUID.class),
                preparedDimensionKeys(rs)),
        courseId);
  }

  /** Lista los casos (resumen) de una versión del golden set.
   * @param versionId versión a consultar.
   * @return los casos de la versión, en orden. */
  List<GoldenSetCaseSummary> cases(UUID versionId) {
    return jdbc.query(
        """
        select id, case_order, author, review_state from llm.golden_set_cases
        where golden_set_version_id = ? order by case_order
        """,
        (rs, row) ->
            new GoldenSetCaseSummary(
                rs.getObject("id", UUID.class),
                rs.getInt(COL_CASE_ORDER),
                rs.getString("author"),
                rs.getString("review_state")),
        versionId);
  }

  /** Cuenta los casos de una versión del golden set.
   * @param versionId versión a consultar.
   * @return la cantidad de casos. */
  @Override
  public int countCases(UUID versionId) {
    Integer count =
        jdbc.queryForObject(
            "select count(*) from llm.golden_set_cases where golden_set_version_id = ?",
            Integer.class,
            versionId);
    return count == null ? 0 : count;
  }

  /** Verifica que cada caso del Golden Set contenga una referencia numérica
   * (0..100) para cada clave de la rúbrica seleccionada.
   * @param versionId versión de Golden Set
   * @param dimensionKeys claves requeridas por la rúbrica
   * @return {@code true} sólo si todos los casos tienen todas las claves */
  @Override
  public boolean hasCompleteReferenceScores(UUID versionId, java.util.Collection<String> dimensionKeys) {
    if (dimensionKeys == null || dimensionKeys.isEmpty()) {
      return false;
    }
    Integer missing =
        jdbc.queryForObject(
            """
            select count(*) from llm.golden_set_cases c
            where c.golden_set_version_id = ?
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
                       else false end
                )
              )
            """,
            Integer.class,
            versionId,
            dimensionKeys.toArray(String[]::new));
    return missing != null && missing == 0;
  }

  /** Busca una versión puntual del golden set del curso, con sus casos.
   * @param courseId curso propietario del golden set.
   * @param versionId versión a buscar.
   * @return la versión si existe. */
  public Optional<CourseGoldenSetView> find(UUID courseId, UUID versionId) {
    return jdbc
        .query(
            """
select v.id, v.family_id, v.version_no, v.state::text as state, v.based_on_version_id, f.name,
  v.created_at, v.created_by_user_id, v.prepared_for_rubric_version_id, v.prepared_dimension_keys
from llm.golden_set_versions v join llm.golden_set_families f on f.id = v.family_id
where v.id = ? and f.scope = 'COURSE' and f.course_id = ? and f.deleted_at is null and v.deleted_at is null
""",
            (rs, row) ->
                new CourseGoldenSetView(
                    rs.getObject("id", UUID.class),
                    rs.getObject(COL_FAMILY_ID, UUID.class),
                    rs.getString(COL_NAME),
                    rs.getInt(COL_VERSION_NO),
                    rs.getString(COL_STATE),
                    rs.getObject(COL_BASED_ON_VERSION_ID, UUID.class),
                    cases(rs.getObject("id", UUID.class)),
                    rs.getObject("created_at", OffsetDateTime.class),
                    rs.getObject("created_by_user_id", UUID.class),
                    rs.getObject(COL_PREPARED_FOR, UUID.class),
                    preparedDimensionKeys(rs)),
            versionId,
            courseId)
        .stream()
        .findFirst();
  }

  /** Busca la cabecera de una versión del golden set del curso, sin sus casos.
   * @param courseId curso propietario del golden set.
   * @param versionId versión a buscar.
   * @return la versión si existe y no fue borrada. */
  @Override
  public Optional<CourseGoldenSetVersion> findVersion(UUID courseId, UUID versionId) {
    return jdbc
        .query(
            """
select v.id, v.family_id, v.version_no, v.state::text as state, v.based_on_version_id,
  v.prepared_for_rubric_version_id, v.prepared_dimension_keys
from llm.golden_set_versions v join llm.golden_set_families f on f.id = v.family_id
where v.id = ? and f.scope = 'COURSE' and f.course_id = ? and f.deleted_at is null and v.deleted_at is null
""",
            (rs, row) ->
                new CourseGoldenSetVersion(
                    rs.getObject("id", UUID.class),
                    rs.getObject(COL_FAMILY_ID, UUID.class),
                    rs.getInt(COL_VERSION_NO),
                    rs.getString(COL_STATE),
                    rs.getObject(COL_BASED_ON_VERSION_ID, UUID.class),
                    rs.getObject(COL_PREPARED_FOR, UUID.class),
                    preparedDimensionKeys(rs)),
            versionId,
            courseId)
        .stream()
        .findFirst();
  }

  /** Busca el detalle completo de una versión del golden set del curso, con
   * transcripciones y puntajes de referencia de cada caso.
   * @param courseId curso propietario del golden set.
   * @param versionId versión a buscar.
   * @return el detalle si la versión existe. */
  public Optional<GoldenSetDetail> findDetail(UUID courseId, UUID versionId) {
    return jdbc
        .query(
            """
select v.id, v.family_id, v.version_no, v.state::text as state, v.based_on_version_id, f.name,
  v.prepared_for_rubric_version_id, v.prepared_dimension_keys
from llm.golden_set_versions v join llm.golden_set_families f on f.id = v.family_id
where v.id = ? and f.scope = 'COURSE' and f.course_id = ? and f.deleted_at is null and v.deleted_at is null
""",
            (rs, row) ->
                new GoldenSetDetail(
                    rs.getObject("id", UUID.class),
                    rs.getObject(COL_FAMILY_ID, UUID.class),
                    rs.getString(COL_NAME),
                    rs.getInt(COL_VERSION_NO),
                    rs.getString(COL_STATE),
                    rs.getObject(COL_BASED_ON_VERSION_ID, UUID.class),
                    caseDetails(rs.getObject("id", UUID.class)),
                    rs.getObject(COL_PREPARED_FOR, UUID.class),
                    preparedDimensionKeys(rs), null),
            versionId,
            courseId)
        .stream()
        .findFirst();
  }

  /** Busca varios detalles del curso en una sola consulta SQL, incluyendo los
   * casos.
   * @param courseId curso propietario.
   * @param versionIds versiones solicitadas.
   * @return detalles en el orden de entrada, omitiendo versiones inexistentes.
   */
  @Override
  public List<GoldenSetDetail> findDetails(UUID courseId, List<UUID> versionIds) {
    if (versionIds.isEmpty()) {
      return List.of();
    }
    String placeholders = String.join(",", java.util.Collections.nCopies(versionIds.size(), "?"));
    String sql = """
select v.id, v.family_id, v.version_no, v.state::text as state, v.based_on_version_id, f.name,
  v.prepared_for_rubric_version_id, v.prepared_dimension_keys,
  c.id as case_id, c.case_order, c.transcript, c.reference_scores
from llm.golden_set_versions v
join llm.golden_set_families f on f.id = v.family_id
left join llm.golden_set_cases c on c.golden_set_version_id = v.id
where v.id in (%s) and f.scope = 'COURSE' and f.course_id = ?
  and f.deleted_at is null and v.deleted_at is null
order by array_position(array[%s]::uuid[], v.id), c.case_order
""".formatted(placeholders, String.join(",", java.util.Collections.nCopies(versionIds.size(), "?")));
    Object[] args = new Object[versionIds.size() * 2 + 1];
    for (int i = 0; i < versionIds.size(); i++) {
      args[i] = versionIds.get(i);
      args[versionIds.size() + 1 + i] = versionIds.get(i);
    }
    args[versionIds.size()] = courseId;
    Map<UUID, BatchDetailBuilder> details = new LinkedHashMap<>();
    jdbc.query(sql, rs -> {
      UUID id = rs.getObject("id", UUID.class);
      BatchDetailBuilder builder = details.get(id);
      if (builder == null) {
        var header =
            new GoldenSetDetail(
                id,
                rs.getObject(COL_FAMILY_ID, UUID.class),
                rs.getString(COL_NAME),
                rs.getInt(COL_VERSION_NO),
                rs.getString(COL_STATE),
                rs.getObject(COL_BASED_ON_VERSION_ID, UUID.class),
                List.of(),
                rs.getObject(COL_PREPARED_FOR, UUID.class),
                preparedDimensionKeys(rs), null);
        builder = new BatchDetailBuilder(header);
        details.put(id, builder);
      }
      UUID caseId = rs.getObject("case_id", UUID.class);
      if (caseId != null) {
        builder.cases().add(new GoldenSetDetail.CaseItem(
            caseId,
            rs.getInt(COL_CASE_ORDER),
            jsonNode(rs.getString("transcript")),
            jsonNode(rs.getString("reference_scores"))));
      }
    }, args);
    return versionIds.stream().map(details::get).filter(java.util.Objects::nonNull)
        .map(BatchDetailBuilder::build).toList();
  }

  /** Acumula las filas de una consulta de detalle en una respuesta por versión.
   */
  private static final class BatchDetailBuilder {
    /** Cabecera de versión compartida por las filas de casos. */
    private final GoldenSetDetail header;
    /** Casos acumulados desde la consulta agregada. */
    private final List<GoldenSetDetail.CaseItem> caseItems = new java.util.ArrayList<>();

    private BatchDetailBuilder(GoldenSetDetail headerParam) {
      this.header = headerParam;
    }

    private List<GoldenSetDetail.CaseItem> cases() {
      return caseItems;
    }

    private GoldenSetDetail build() {
      return new GoldenSetDetail(
          header.id(), header.familyId(), header.name(), header.version(), header.state(),
          header.basedOnVersionId(), List.copyOf(caseItems), header.preparedForRubricVersionId(),
          header.preparedDimensionKeys(), null);
    }
  }

  /** Lee la foto congelada de claves de dimensión de la versión, vacía si no
   * fue derivada para un pack.
   * @param rs fila con prepared_dimension_keys.
   * @return las claves de dimensión. */
  static List<String> preparedDimensionKeys(java.sql.ResultSet rs) throws java.sql.SQLException {
    java.sql.Array keys = rs.getArray("prepared_dimension_keys");
    return keys == null ? List.of() : List.of((String[]) keys.getArray());
  }

  /** Lista el detalle de los casos de una versión del golden set.
   * @param versionId versión a consultar.
   * @return el detalle de los casos de la versión, en orden. */
  List<GoldenSetDetail.CaseItem> caseDetails(UUID versionId) {
    return jdbc.query(
        "select id, case_order, transcript, reference_scores, challenge_context, safe_metadata,"
            + " author, review_state, score_justifications, score_sources, rehearsal_scores, rehearsal_team"
            + " from llm.golden_set_cases where golden_set_version_id = ? order by case_order",
        (rs, row) ->
            new GoldenSetDetail.CaseItem(
                rs.getObject("id", UUID.class),
                rs.getInt(COL_CASE_ORDER),
                jsonNode(rs.getString("transcript")),
                jsonNode(rs.getString("reference_scores")),
                jsonNodeOrNull(rs.getString("challenge_context")),
                jsonNodeOrNull(rs.getString("safe_metadata")),
                rs.getString("author"),
                rs.getString("review_state"),
                jsonNodeOrNull(rs.getString("score_justifications")),
                jsonNodeOrNull(rs.getString("score_sources")),
                jsonNodeOrNull(rs.getString("rehearsal_scores")),
                jsonNodeOrNull(rs.getString("rehearsal_team"))),
        versionId);
  }

  /** Agrega un caso a un borrador de golden set del curso.
   * @param courseId curso propietario del golden set.
   * @param versionId versión en borrador a la que se agrega el caso.
   * @param input datos del caso a agregar.
   * @return el caso agregado, si la versión existe, es del curso y está */
  public Optional<GoldenSetCaseSummary> addDraftCase(
      UUID courseId, UUID versionId, GoldenSetCaseInput input) {
    UUID id = UUID.randomUUID();
    int inserted =
        jdbc.update(
            """
insert into llm.golden_set_cases (id, golden_set_version_id, case_order, transcript, challenge_context,
  safe_metadata, author, reference_scores, score_justifications, score_sources, rehearsal_scores)
select ?, v.id, coalesce((select max(case_order) + 1 from llm.golden_set_cases where golden_set_version_id = v.id), 0),
  cast(? as jsonb), cast(? as jsonb), cast(? as jsonb), ?, cast(? as jsonb), cast(? as jsonb), cast(? as jsonb), cast(? as jsonb)
from llm.golden_set_versions v join llm.golden_set_families f on f.id = v.family_id
where v.id = ? and v.state = 'DRAFT' and f.scope = 'COURSE' and f.course_id = ?
""",
            id,
            input.transcript().toString(),
            json(input.challengeContext()),
            jsonObject(input.metadata()),
            input.author(),
            input.referenceScores().toString(),
            jsonObject(input.scoreJustifications()),
            jsonObject(input.scoreSources()),
            input.rehearsalScores() == null ? null : input.rehearsalScores().toString(),
            versionId,
            courseId);
    return inserted == 0
        ? Optional.empty()
        : Optional.of(
            new GoldenSetCaseSummary(id, cases(versionId).size() - 1, input.author(), STATE_DRAFT));
  }

  /** @param courseId curso propietario del golden set.
   * @param versionId versión en borrador a la que pertenece el caso.
   * @param caseId caso a actualizar.
   * @param input datos actualizados del caso.
   * @return el caso actualizado, si existen, son del curso y la versión
   *     está en borrador */
  public Optional<GoldenSetCaseSummary> updateDraftCase(
      UUID courseId, UUID versionId, UUID caseId, GoldenSetCaseInput input) {
    int updated =
        jdbc.update(
            """
update llm.golden_set_cases c set transcript = cast(? as jsonb), challenge_context = cast(? as jsonb),
  safe_metadata = cast(? as jsonb), author = ?, reference_scores = cast(? as jsonb), score_justifications = cast(? as jsonb),
  score_sources = coalesce(cast(? as jsonb), c.score_sources),
  rehearsal_scores = coalesce(cast(? as jsonb), c.rehearsal_scores),
  rehearsal_team = coalesce(cast(? as jsonb), c.rehearsal_team)
from llm.golden_set_versions v join llm.golden_set_families f on f.id = v.family_id
where c.id = ? and c.golden_set_version_id = v.id and v.id = ? and v.state = 'DRAFT'
  and f.scope = 'COURSE' and f.course_id = ?
""",
            input.transcript().toString(),
            json(input.challengeContext()),
            jsonObject(input.metadata()),
            input.author(),
            input.referenceScores().toString(),
            jsonObject(input.scoreJustifications()),
            input.scoreSources() == null ? null : input.scoreSources().toString(),
            input.rehearsalScores() == null ? null : input.rehearsalScores().toString(),
            input.rehearsalTeam() == null ? null : input.rehearsalTeam().toString(),
            caseId,
            versionId,
            courseId);
    if (updated == 0) {
      return Optional.empty();
    }
    return jdbc
        .query(
            "select id, case_order, author, review_state from llm.golden_set_cases where id = ?",
            (rs, row) ->
                new GoldenSetCaseSummary(
                    rs.getObject("id", UUID.class),
                    rs.getInt(COL_CASE_ORDER),
                    rs.getString("author"),
                    rs.getString("review_state")),
            caseId)
        .stream()
        .findFirst();
  }

  /** Serializa un nodo JSON para persistir como columna {@code jsonb}, o {@code
   * "null"} si es nulo/JSON null.
   * @param value nodo a serializar.
   * @return el JSON serializado. */
  String json(JsonNode value) {
    return value == null || value.isNull() ? "null" : value.toString();
  }

  /** Igual que {@link #json(JsonNode)} pero usa {@code "{}"} como valor por
   * defecto en vez de {@code "null"}, para columnas que deben quedar como
   * objeto vacío.
   * @param value nodo a serializar.
   * @return el JSON serializado. */
  String jsonObject(JsonNode value) {
    return value == null || value.isNull() ? "{}" : value.toString();
  }

  /** Deserializa una columna JSON persistida.
   * @param value JSON crudo a deserializar.
   * @return el nodo deserializado.
   * @throws IllegalStateException si el JSON no se puede leer. */
  private JsonNode jsonNode(String value) {
    try {
      return DEFAULT_MAPPER.readTree(value);
    } catch (Exception exception) {
      throw new IllegalStateException("No se pudo leer un caso Golden Set", exception);
    }
  }

  /** @param value columna JSON que puede venir nula
   * @return el JSON leído, o {@code null} si la columna es nula */
  private JsonNode jsonNodeOrNull(String value) {
    return value == null ? null : jsonNode(value);
  }

  /** Quita un caso de un borrador de golden set del curso.
   * @param courseId curso propietario del golden set.
   * @param versionId versión en borrador a la que pertenece el caso.
   * @param caseId caso a quitar.
   * @return si se quitó: el caso existe, es del curso y la versión está en
   *     borrador */
  @Override
  public boolean deleteDraftCase(UUID courseId, UUID versionId, UUID caseId) {
    return jdbc.update(
        """
delete from llm.golden_set_cases c
using llm.golden_set_versions v, llm.golden_set_families f
where c.id = ? and c.golden_set_version_id = v.id and v.id = ? and v.state = 'DRAFT'
  and f.id = v.family_id and f.scope = 'COURSE' and f.course_id = ?
  and f.deleted_at is null and v.deleted_at is null
""",
        caseId,
        versionId,
        courseId) == 1;
  }

  /** Publica un borrador de golden set del curso.
   * @param courseId curso propietario del golden set.
   * @param versionId versión a publicar.
   * @return {@code true} si se publicó (existía, era del curso y estaba */
  public boolean publishDraft(UUID courseId, UUID versionId) {
    return jdbc.update(
            """
update llm.golden_set_versions v
set state = 'PUBLISHED', published_at = now()
from llm.golden_set_families f
where v.family_id = f.id and v.id = ? and v.state = 'DRAFT' and f.course_id = ? and f.scope = 'COURSE'
""",
            versionId,
            courseId)
        == 1;
  }

  /** Nuevo borrador desde una versión publicada; hereda el pack de la base.
   * @param courseId curso propietario del golden set.
   * @param publishedVersionId versión publicada de la que se parte.
   * @param actorId usuario que crea el borrador.
   * @return el nuevo borrador, si la versión base existe, está publicada */
  public Optional<CourseGoldenSetVersion> createNextDraft(
      UUID courseId, UUID publishedVersionId, UUID actorId) {
    return resolveNextDraftTarget(courseId, publishedVersionId)
        .map(target -> insertDraft(target, publishedVersionId, actorId, target.pack()));
  }

  /** @param courseId curso propietario
   * @param publishedVersionId versión base publicada
   * @param actorId usuario que crea el borrador
   * @param rubricVersionId pack que motiva la derivación
   * @param dimensionKeys claves al momento de derivar
   * @return el nuevo borrador, si la base existe y está publicada */
  public Optional<CourseGoldenSetVersion> createNextDraftPreparedForRubric(
      UUID courseId, UUID publishedVersionId, UUID actorId,
      UUID rubricVersionId, List<String> dimensionKeys) {
    return resolveNextDraftTarget(courseId, publishedVersionId)
        .map(target -> insertDraft(target, publishedVersionId, actorId,
            new PreparedPack(rubricVersionId, dimensionKeys, null)));
  }

  /** @param target familia y número de versión del borrador.
   * @param publishedVersionId versión base publicada, cuyos casos se clonan.
   * @param actorId usuario que crea el borrador.
   * @param pack pack para el que se prepara (sin fecha: ahora), o {@code null}.
   * @return el borrador creado. */
  private CourseGoldenSetVersion insertDraft(NextDraftTarget target, UUID publishedVersionId,
      UUID actorId, PreparedPack pack) {
    UUID newVersionId = UUID.randomUUID();
    boolean prepared = pack != null;
    jdbc.update(
        """
insert into llm.golden_set_versions (id, family_id, version_no, state, based_on_version_id,
  created_by_user_id, prepared_for_rubric_version_id, prepared_dimension_keys, prepared_at)
values (?, ?, ?, 'DRAFT', ?, ?, ?, cast(? as text[]),
  case when ? then coalesce(cast(? as timestamptz), now()) end)
""",
        newVersionId,
        target.familyId(),
        target.nextVersion(),
        publishedVersionId,
        actorId,
        prepared ? pack.rubricVersionId() : null,
        prepared ? toTextArray(pack.dimensionKeys()) : null,
        prepared,
        prepared ? pack.preparedAt() : null);
    cloneCases(newVersionId, publishedVersionId);
    return new CourseGoldenSetVersion(
        newVersionId, target.familyId(), target.nextVersion(), STATE_DRAFT, publishedVersionId,
        prepared ? pack.rubricVersionId() : null, prepared ? pack.dimensionKeys() : List.of());
  }

  /** Resuelve dónde clonar una versión publicada de golden set del curso.
   * @param courseId curso propietario del golden set.
   * @param publishedVersionId versión publicada de la que se parte.
   * @return familia, siguiente número de versión y pack de la base, si la
   *     base existe, está publicada y pertenece al curso. */
  private Optional<NextDraftTarget> resolveNextDraftTarget(UUID courseId, UUID publishedVersionId) {
    var bases =
        jdbc.query(
            """
            select f.id as family_id, f.name, v.version_no,
              v.prepared_for_rubric_version_id, v.prepared_dimension_keys, v.prepared_at
            from llm.golden_set_versions v join llm.golden_set_families f on f.id = v.family_id
            where v.id = ? and v.state = 'PUBLISHED' and f.course_id = ? and f.scope = 'COURSE'
            """,
            (rs, row) -> {
              UUID rubricVersionId = rs.getObject(COL_PREPARED_FOR, UUID.class);
              return new BaseVersion(rs.getObject(COL_FAMILY_ID, UUID.class),
                  rubricVersionId == null ? null : new PreparedPack(rubricVersionId,
                      preparedDimensionKeys(rs), rs.getObject("prepared_at", OffsetDateTime.class)));
            },
            publishedVersionId,
            courseId);
    if (bases.isEmpty()) {
      return Optional.empty();
    }
    BaseVersion base = bases.getFirst();
    Integer nextVersion =
        jdbc.queryForObject(
            "select coalesce(max(version_no), 0) + 1 from llm.golden_set_versions where family_id ="
                + " ?",
            Integer.class,
            base.familyId());
    return Optional.of(new NextDraftTarget(base.familyId(), nextVersion, base.pack()));
  }

  /** Clona los casos de una versión de golden set en otra.
   * @param newVersionId versión destino.
   * @param sourceVersionId versión de origen. */
  void cloneCases(UUID newVersionId, UUID sourceVersionId) {
    jdbc.update(
        """
insert into llm.golden_set_cases
  (golden_set_version_id, case_order, review_state, transcript, challenge_context, safe_metadata,
   author, reference_scores, score_justifications, score_sources, rehearsal_scores, rehearsal_team)
select ?, case_order, review_state, transcript, challenge_context, safe_metadata, author, reference_scores,
score_justifications, score_sources, rehearsal_scores, rehearsal_team
from llm.golden_set_cases where golden_set_version_id = ? order by case_order
""",
        newVersionId,
        sourceVersionId);
  }

  /** Convierte una lista de claves al literal de array de Postgres que
   * acepta un parámetro JDBC {@code text[]}.
   * @param values claves de dimensión.
   * @return el array JDBC, o {@code null} si no hay claves. */
  private String[] toTextArray(List<String> values) {
    return values == null ? null : values.toArray(new String[0]);
  }

  // Pack para el que se derivó una versión: claves y fecha de la derivación.
  private record PreparedPack(UUID rubricVersionId, List<String> dimensionKeys,
      OffsetDateTime preparedAt) { }

  // Versión publicada de la que se parte: su familia y su pack, si tiene.
  private record BaseVersion(UUID familyId, PreparedPack pack) { }

  // Dónde va el nuevo borrador y qué pack hereda.
  private record NextDraftTarget(UUID familyId, Integer nextVersion, PreparedPack pack) { }

  /** A conservative logical deletion: the target draft must never have been
   * published or used.
   * @param courseId curso propietario del borrador.
   * @param versionId borrador a eliminar.
   * @param actorId usuario que realiza la eliminación.
   * @return {@code true} si se eliminó (el borrador existía, era del curso */
  public boolean softDeleteUnusedDraft(UUID courseId, UUID versionId, UUID actorId) {
    return jdbc.update(
            """
update llm.golden_set_versions version
set deleted_at = now(), deleted_by_user_id = ?
from llm.golden_set_families family
where version.family_id = family.id and version.id = ? and version.state = 'DRAFT'
  and version.deleted_at is null and family.deleted_at is null and family.scope = 'COURSE' and family.course_id = ?
  and not exists (select 1 from llm.calibration_runs run where run.golden_set_version_id = version.id)
  and not exists (select 1 from llm.active_calibrations active join llm.calibration_runs run
    on run.id = active.calibration_run_id where run.golden_set_version_id = version.id)
  and not exists (select 1 from llm.challenge_calibration_assignments assignment join llm.calibration_runs run
    on run.id = assignment.calibration_run_id where run.golden_set_version_id = version.id)
  and not exists (select 1 from llm.pending_evaluations pending join llm.calibration_runs run
    on run.id = pending.calibration_run_id where run.golden_set_version_id = version.id)
""",
            actorId,
            versionId,
            courseId)
        == 1;
  }

  /** Los casos de una versión (publicada o no) para correr una calibración —
   * `transcript`/`challengeContext`/`referenceScores` tal cual quedaron
   * persistidos.
   * @param goldenSetVersionId versión del golden set a consultar.
   * @return los casos de la versión, en orden. */
  public List<ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetCaseDetail> casesOf(
      UUID goldenSetVersionId) {
    return jdbc.query(
        """
        select id, transcript, challenge_context, reference_scores from llm.golden_set_cases
        where golden_set_version_id = ? order by case_order
        """,
        (rs, row) ->
            new ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetCaseDetail(
                rs.getObject("id", UUID.class),
                readTree(rs.getString("transcript")),
                readTree(rs.getString("challenge_context")),
                readTree(rs.getString("reference_scores"))),
        goldenSetVersionId);
  }

  private JsonNode readTree(String json) {
    try {
      return mapper.readTree(json);
    } catch (Exception exception) {
      throw new IllegalStateException("No se pudo leer un caso del golden set", exception);
    }
  }

  private record Source(UUID id, String name) { }
}

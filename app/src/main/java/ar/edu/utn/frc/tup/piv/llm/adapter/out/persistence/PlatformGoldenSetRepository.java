package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.PlatformGoldenSetPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.CourseGoldenSetVersion;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.CourseGoldenSetView;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetCaseInput;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetCaseSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetDetail;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Golden set institucional (2026-10-24): las familias de alcance PLATFORM que
 * arma el admin, que el perfil institucional calibra y que los cursos copian
 * como base. Misma tabla y mismo ciclo que el de curso, sin curso dueño. Los
 * casos y el JSON se leen con los lectores del repositorio de curso. */
@Repository
public class PlatformGoldenSetRepository implements PlatformGoldenSetPort {
  /** Versión y familia vigentes de alcance plataforma. */
  private static final String PLATFORM_FAMILY =
      " f.scope = 'PLATFORM' and f.course_id is null and f.deleted_at is null"
          + " and v.deleted_at is null and f.organization_id = ?";
  /** Cabecera que comparten las lecturas de versión. */
  private static final String VERSION_HEADER =
      "select v.id, v.family_id, v.version_no, v.state::text as state, v.based_on_version_id,"
          + " f.name, v.created_at, v.created_by_user_id, v.prepared_for_rubric_version_id,"
          + " v.prepared_dimension_keys from llm.golden_set_versions v"
          + " join llm.golden_set_families f on f.id = v.family_id where";
  /** Columna de la versión. */
  private static final String COL_ID = "id";
  /** Columna de la familia. */
  private static final String COL_FAMILY_ID = "family_id";
  /** Columna del número de versión. */
  private static final String COL_VERSION_NO = "version_no";
  /** Columna del estado. */
  private static final String COL_STATE = "state";
  /** Columna de la versión de origen. */
  private static final String COL_BASED_ON = "based_on_version_id";
  /** Columna del nombre de la familia. */
  private static final String COL_NAME = "name";
  /** Estado de un borrador. */
  private static final String STATE_DRAFT = "DRAFT";
  /** Lock de transacción que serializa las altas por nombre. */
  private static final String NAME_LOCK_KEY = "llm.golden_set_families.platform_name";
  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;
  /** Lectores de casos y de JSON compartidos con el golden set de curso. */
  private final CourseGoldenSetRepository shared;
  /** Organización del admin, dueña de lo que arma. */
  private final OrganizationScopeContext organizations;

  /** @param jdbcParam plantilla JDBC del datasource propio del servicio
   * @param sharedParam repositorio de curso, por sus lectores de casos
   * @param organizationsParam organización del admin */
  public PlatformGoldenSetRepository(JdbcTemplate jdbcParam, CourseGoldenSetRepository sharedParam,
      OrganizationScopeContext organizationsParam) {
    this.jdbc = jdbcParam;
    this.shared = sharedParam;
    this.organizations = organizationsParam;
  }

  /** @return las versiones institucionales con sus casos, por nombre y versión */
  @Override
  public List<CourseGoldenSetView> list() {
    return jdbc.query(
        VERSION_HEADER + PLATFORM_FAMILY + " order by f.name, v.version_no desc",
        (rs, row) -> view(rs), organizations.organizationFilter());
  }

  /** @param name nombre de la familia
   * @param actorId admin que la crea
   * @return el primer borrador de la familia nueva; vacío si el nombre ya
   *     está en uso */
  @Override
  public Optional<CourseGoldenSetVersion> createDraft(String name, UUID actorId) {
    // Sin índice único para PLATFORM (el de nombre es solo de COURSE): el lock
    // de
    // la transacción serializa las altas para que dos con el mismo nombre no
    // pasen.
    jdbc.queryForList("select pg_advisory_xact_lock(hashtext(?))", NAME_LOCK_KEY);
    Boolean taken = jdbc.queryForObject(
        "select exists(select 1 from llm.golden_set_families f where f.scope = 'PLATFORM'"
            + " and f.course_id is null and f.deleted_at is null and lower(f.name) = lower(?)"
            + " and f.organization_id = ?)",
        Boolean.class, name, organizations.organizationFilter());
    if (Boolean.TRUE.equals(taken)) {
      return Optional.empty();
    }
    UUID familyId = UUID.randomUUID();
    UUID versionId = UUID.randomUUID();
    jdbc.update(
        "insert into llm.golden_set_families (id, scope, course_id, name, next_version,"
            + " created_by_user_id, organization_id) values (?, 'PLATFORM', null, ?, 2, ?, ?)",
        familyId, name, actorId, organizations.organizationForWrite());
    jdbc.update(
        "insert into llm.golden_set_versions (id, family_id, version_no, state, created_by_user_id)"
            + " values (?, ?, 1, 'DRAFT', ?)",
        versionId, familyId, actorId);
    return Optional.of(new CourseGoldenSetVersion(versionId, familyId, 1, STATE_DRAFT, null));
  }

  /** @param versionId versión institucional
   * @return cuántos casos tiene */
  @Override
  public int countCases(UUID versionId) {
    return shared.countCases(versionId);
  }

  /** @param versionId versión institucional
   * @return la versión con el detalle de sus casos, si existe */
  @Override
  public Optional<GoldenSetDetail> findDetail(UUID versionId) {
    return jdbc.query(VERSION_HEADER + " v.id = ? and" + PLATFORM_FAMILY,
            (rs, row) -> new GoldenSetDetail(
                rs.getObject(COL_ID, UUID.class),
                rs.getObject(COL_FAMILY_ID, UUID.class),
                rs.getString(COL_NAME),
                rs.getInt(COL_VERSION_NO),
                rs.getString(COL_STATE),
                rs.getObject(COL_BASED_ON, UUID.class),
                shared.caseDetails(rs.getObject(COL_ID, UUID.class)),
                rs.getObject("prepared_for_rubric_version_id", UUID.class),
                CourseGoldenSetRepository.preparedDimensionKeys(rs), null),
            versionId, organizations.organizationFilter())
        .stream().findFirst();
  }

  /** @param versionId versión institucional
   * @return la cabecera de la versión, si existe */
  @Override
  public Optional<CourseGoldenSetVersion> findVersion(UUID versionId) {
    return jdbc.query(VERSION_HEADER + " v.id = ? and" + PLATFORM_FAMILY,
            (rs, row) -> new CourseGoldenSetVersion(
                rs.getObject(COL_ID, UUID.class),
                rs.getObject(COL_FAMILY_ID, UUID.class),
                rs.getInt(COL_VERSION_NO),
                rs.getString(COL_STATE),
                rs.getObject(COL_BASED_ON, UUID.class)),
            versionId, organizations.organizationFilter())
        .stream().findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public boolean prepareDraft(UUID versionId, UUID rubricVersionId, List<String> dimensionKeys) {
    return jdbc.update(
        "update llm.golden_set_versions v set prepared_for_rubric_version_id = ?,"
            + " prepared_dimension_keys = cast(? as text[]), prepared_at = now()"
            + " from llm.golden_set_families f where f.id = v.family_id and v.id = ?"
            + " and v.state = 'DRAFT' and" + PLATFORM_FAMILY,
        rubricVersionId, dimensionKeys.toArray(new String[0]), versionId,
        organizations.organizationFilter()) == 1;
  }

  /** @param versionId borrador institucional
   * @param input caso a agregar
   * @return el caso agregado, o vacío si la versión no es un borrador institucional */
  @Override
  public Optional<GoldenSetCaseSummary> addDraftCase(UUID versionId, GoldenSetCaseInput input) {
    UUID id = UUID.randomUUID();
    // El orden sale del propio insert: contar los casos falla si se quitó
    // uno del medio.
    List<Integer> order = jdbc.query(
        "insert into llm.golden_set_cases (id, golden_set_version_id, case_order, transcript,"
            + " challenge_context, safe_metadata, author, reference_scores, score_justifications)"
            + " select ?, v.id, coalesce((select max(case_order) + 1 from llm.golden_set_cases"
            + " where golden_set_version_id = v.id), 0), cast(? as jsonb), cast(? as jsonb),"
            + " cast(? as jsonb), ?, cast(? as jsonb), cast(? as jsonb)"
            + " from llm.golden_set_versions v join llm.golden_set_families f on f.id = v.family_id"
            + " where v.id = ? and v.state = 'DRAFT' and" + PLATFORM_FAMILY
            + " returning case_order",
        (rs, row) -> rs.getInt("case_order"),
        id, input.transcript().toString(), shared.json(input.challengeContext()),
        shared.jsonObject(input.metadata()), input.author(), input.referenceScores().toString(),
        shared.jsonObject(input.scoreJustifications()), versionId, organizations.organizationFilter());
    return order.stream().findFirst()
        .map(caseOrder -> new GoldenSetCaseSummary(id, caseOrder, input.author(), STATE_DRAFT));
  }

  /** @param versionId borrador institucional
   * @param caseId caso del borrador
   * @param input contenido nuevo del caso
   * @return el caso actualizado, o vacío si no está en un borrador institucional */
  @Override
  public Optional<GoldenSetCaseSummary> updateDraftCase(
      UUID versionId, UUID caseId, GoldenSetCaseInput input) {
    int updated = jdbc.update(
        "update llm.golden_set_cases c set transcript = cast(? as jsonb),"
            + " challenge_context = cast(? as jsonb), safe_metadata = cast(? as jsonb), author = ?,"
            + " reference_scores = cast(? as jsonb), score_justifications = cast(? as jsonb)"
            + " from llm.golden_set_versions v join llm.golden_set_families f on f.id = v.family_id"
            + " where c.id = ? and c.golden_set_version_id = v.id and v.id = ? and v.state = 'DRAFT'"
            + " and" + PLATFORM_FAMILY,
        input.transcript().toString(), shared.json(input.challengeContext()),
        shared.jsonObject(input.metadata()), input.author(), input.referenceScores().toString(),
        shared.jsonObject(input.scoreJustifications()), caseId, versionId,
        organizations.organizationFilter());
    if (updated == 0) {
      return Optional.empty();
    }
    return shared.cases(versionId).stream().filter(item -> item.id().equals(caseId)).findFirst();
  }

  /** @param versionId borrador institucional
   * @param caseId caso a quitar
   * @return si se quitó: el caso existe y su versión es un borrador institucional */
  @Override
  public boolean deleteDraftCase(UUID versionId, UUID caseId) {
    return jdbc.update(
        "delete from llm.golden_set_cases c using llm.golden_set_versions v,"
            + " llm.golden_set_families f where c.id = ? and c.golden_set_version_id = v.id"
            + " and v.id = ? and v.state = 'DRAFT' and f.id = v.family_id and" + PLATFORM_FAMILY,
        caseId, versionId, organizations.organizationFilter()) == 1;
  }

  /** @param versionId borrador institucional
   * @return si se publicó: existía y era un borrador institucional */
  @Override
  public boolean publishDraft(UUID versionId) {
    return jdbc.update(
        "update llm.golden_set_versions v set state = 'PUBLISHED', published_at = now()"
            + " from llm.golden_set_families f where v.family_id = f.id and v.id = ?"
            + " and v.state = 'DRAFT' and" + PLATFORM_FAMILY,
        versionId, organizations.organizationFilter()) == 1;
  }

  /** @param publishedVersionId versión institucional publicada de la que se parte
   * @param actorId admin que crea el borrador
   * @return el borrador nuevo con los casos copiados; vacío si la base no está
   *     publicada */
  @Override
  public Optional<CourseGoldenSetVersion> createNextDraft(UUID publishedVersionId, UUID actorId) {
    List<UUID> family = jdbc.query(
        "select f.id from llm.golden_set_versions v join llm.golden_set_families f"
            + " on f.id = v.family_id where v.id = ? and v.state = 'PUBLISHED' and" + PLATFORM_FAMILY,
        (rs, row) -> rs.getObject(COL_ID, UUID.class), publishedVersionId, organizations.organizationFilter());
    if (family.isEmpty()) {
      return Optional.empty();
    }
    UUID familyId = family.getFirst();
    Integer nextVersion = jdbc.queryForObject(
        "select coalesce(max(version_no), 0) + 1 from llm.golden_set_versions where family_id = ?",
        Integer.class, familyId);
    UUID newVersionId = UUID.randomUUID();
    jdbc.update(
        "insert into llm.golden_set_versions (id, family_id, version_no, state, based_on_version_id,"
            + " created_by_user_id) values (?, ?, ?, 'DRAFT', ?, ?)",
        newVersionId, familyId, nextVersion, publishedVersionId, actorId);
    shared.cloneCases(newVersionId, publishedVersionId);
    return Optional.of(new CourseGoldenSetVersion(
        newVersionId, familyId, nextVersion, STATE_DRAFT, publishedVersionId));
  }

  /** Borrado lógico de un borrador institucional que ninguna corrida usó.
   * @param versionId borrador a borrar
   * @param actorId admin que lo borra
   * @return si se borró */
  @Override
  public boolean softDeleteUnusedDraft(UUID versionId, UUID actorId) {
    return jdbc.update(
        "update llm.golden_set_versions v set deleted_at = now(), deleted_by_user_id = ?"
            + " from llm.golden_set_families f where v.family_id = f.id and v.id = ?"
            + " and v.state = 'DRAFT' and" + PLATFORM_FAMILY
            + " and not exists (select 1 from llm.calibration_runs run"
            + " where run.golden_set_version_id = v.id)",
        actorId, versionId, organizations.organizationFilter()) == 1;
  }

  private CourseGoldenSetView view(java.sql.ResultSet rs) throws java.sql.SQLException {
    UUID id = rs.getObject(COL_ID, UUID.class);
    return new CourseGoldenSetView(
        id,
        rs.getObject(COL_FAMILY_ID, UUID.class),
        rs.getString(COL_NAME),
        rs.getInt(COL_VERSION_NO),
        rs.getString(COL_STATE),
        rs.getObject(COL_BASED_ON, UUID.class),
        shared.cases(id),
        rs.getObject("created_at", OffsetDateTime.class),
        rs.getObject("created_by_user_id", UUID.class),
        rs.getObject("prepared_for_rubric_version_id", UUID.class),
        CourseGoldenSetRepository.preparedDimensionKeys(rs));
  }
}

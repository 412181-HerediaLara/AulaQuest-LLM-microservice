package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.InstitutionalRubricPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.DimensionCustomInput;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.rules.NameKey;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** JDBC de las plantillas institucionales modulares: familia PLATFORM sin
 * curso, versión MODULAR_CUSTOM y dimensiones en rubric_custom_dimensions. */
@Repository
public class JdbcInstitutionalRubricRepository implements InstitutionalRubricPort {
  /** Familia institucional activa. */
  private static final String PLATFORM_FAMILY =
      " f.scope = 'PLATFORM' and f.course_id is null and f.deleted_at is null"
          + " and (f.organization_id = ? or f.organization_id is null)";
  /** Acceso JDBC. */
  private final JdbcTemplate jdbc;
  /** Dimensiones modulares y su lectura efectiva. */
  private final RubricVersionRepository rubrics;
  /** Organización del admin: lee lo suyo y el catálogo, escribe solo lo suyo. */
  private final OrganizationScopeContext organizations;

  /** @param jdbcParam acceso JDBC
   * @param rubricsParam versiones de rúbrica
   * @param organizationsParam organización del admin */
  public JdbcInstitutionalRubricRepository(JdbcTemplate jdbcParam, RubricVersionRepository rubricsParam,
      OrganizationScopeContext organizationsParam) {
    this.jdbc = jdbcParam;
    this.rubrics = rubricsParam;
    this.organizations = organizationsParam;
  }

  /** {@inheritDoc} */
  @Override
  public boolean nameTaken(String name) {
    jdbc.query("select pg_advisory_xact_lock(hashtextextended(?, 0))", rs -> { },
        "institutional-rubric:" + NameKey.of(name));
    List<String> names = jdbc.query("select f.name from llm.rubric_families f where" + PLATFORM_FAMILY,
        (rs, row) -> rs.getString("name"), organizations.organizationFilter());
    return NameKey.anyMatches(names, name);
  }

  /** {@inheritDoc} */
  @Override
  public Saved createPublished(Content content, UUID actorId) {
    UUID familyId = UUID.randomUUID();
    jdbc.update("insert into llm.rubric_families (id, scope, course_id, name, next_version, created_by_user_id,"
        + " organization_id) values (?, 'PLATFORM', null, ?, 2, ?, ?)", familyId, content.name(), actorId,
        organizations.organizationForWrite());
    return publish(familyId, 1, content, new Lineage(null, actorId));
  }

  /** {@inheritDoc} */
  @Override
  public Optional<Saved> createNextPublished(UUID baseVersionId, Content content, UUID actorId) {
    List<UUID> family = jdbc.query("select v.family_id from llm.rubric_version_v2 v join llm.rubric_families f"
        + " on f.id = v.family_id where v.id = ? and v.state = 'PUBLISHED' and" + PLATFORM_FAMILY,
        (rs, row) -> rs.getObject("family_id", UUID.class), baseVersionId, organizations.organizationFilter());
    if (family.isEmpty()) {
      return Optional.empty();
    }
    UUID base = family.get(0);
    String name = jdbc.queryForObject("select name from llm.rubric_families where id = ?", String.class, base);
    UUID owner = jdbc.queryForObject("select organization_id from llm.rubric_families where id = ?",
        UUID.class, base);
    if (owner == null) {
      // Catálogo (M5): de solo lectura; la versión nueva nace en una familia
      // de la organización.
      UUID familyId = UUID.randomUUID();
      jdbc.update("insert into llm.rubric_families (id, scope, course_id, name, next_version, created_by_user_id,"
          + " organization_id) values (?, 'PLATFORM', null, ?, 2, ?, ?)", familyId, name, actorId,
          organizations.organizationForWrite());
      return Optional.of(publish(familyId, 1,
          new Content(name, content.userPrompt(), content.dimensions()), new Lineage(baseVersionId, actorId)));
    }
    UUID familyId = base;
    int next = rubrics.reserveNextVersion(familyId);
    return Optional.of(publish(familyId, next,
        new Content(name, content.userPrompt(), content.dimensions()), new Lineage(baseVersionId, actorId)));
  }

  /** {@inheritDoc} */
  @Override
  public Optional<List<String>> publishedKeys(UUID versionId) {
    return publishedDimensions(versionId).map(dims -> dims.stream().map(DimensionCustomInput::key).toList());
  }

  /** {@inheritDoc} */
  @Override
  public Optional<List<DimensionCustomInput>> publishedDimensions(UUID versionId) {
    Boolean published = jdbc.queryForObject("select exists(select 1 from llm.rubric_version_v2 v"
        + " join llm.rubric_families f on f.id = v.family_id where v.id = ? and v.state = 'PUBLISHED' and"
        + PLATFORM_FAMILY + ")", Boolean.class, versionId, organizations.organizationFilter());
    if (!Boolean.TRUE.equals(published)) {
      return Optional.empty();
    }
    return Optional.of(rubrics.effectiveDimensions(versionId));
  }

  /** {@inheritDoc} */
  @Override
  public Optional<String> publishedName(UUID versionId) {
    return jdbc.queryForList("select f.name from llm.rubric_version_v2 v join llm.rubric_families f"
        + " on f.id = v.family_id where v.id = ? and v.state = 'PUBLISHED' and" + PLATFORM_FAMILY,
        String.class, versionId, organizations.organizationFilter()).stream().findFirst();
  }

  private Saved publish(UUID familyId, int version, Content content, Lineage lineage) {
    UUID id = UUID.randomUUID();
    String prompt = content.userPrompt() == null ? "" : content.userPrompt();
    jdbc.update("insert into llm.rubric_version_v2 (id, family_id, version_no, name, rubric_kind, user_prompt,"
        + " based_on_version_id, created_by_user_id) values (?, ?, ?, ?, 'MODULAR_CUSTOM', ?, ?, ?)",
        id, familyId, version, content.name(), prompt, lineage.baseVersionId(), lineage.actorId());
    rubrics.replaceChallengeCustomDimensions(id, content.dimensions());
    jdbc.update("update llm.rubric_version_v2 set state = 'PUBLISHED', published_at = now() where id = ?", id);
    return new Saved(id, content.name(), version);
  }

  /** @param baseVersionId versión de la que sale, o {@code null}
   * @param actorId admin */
  private record Lineage(UUID baseVersionId, UUID actorId) { }
}

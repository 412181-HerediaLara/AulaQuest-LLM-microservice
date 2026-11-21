package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokProviderPort;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Proveedores BYOK del catálogo, por organización y por curso. */
@Repository
public class ByokProviderRepository implements ByokProviderPort {
  /** Columnas del proveedor. */
  private static final String SELECT = "select id,organization_id,course_cohort_id,provider,label,base_url,known_id,"
      + "created_by,created_at from llm.byok_provider where removed_at is null and organization_id=?";
  /** Orden estable. */
  private static final String ORDER = " order by label,provider,id";

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam plantilla JDBC */
  public ByokProviderRepository(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** {@inheritDoc} */
  @Override
  public List<CatalogProvider> listOrganization(UUID organizationId) {
    return jdbc.query(SELECT + " and course_cohort_id is null" + ORDER, (rs, row) -> provider(rs), organizationId);
  }

  /** {@inheritDoc} */
  @Override
  public List<CatalogProvider> listAllActive(UUID organizationId) {
    return jdbc.query(SELECT + ORDER, (rs, row) -> provider(rs), organizationId);
  }

  /** {@inheritDoc} */
  @Override
  public void lockOrganization(UUID organizationId) {
    jdbc.queryForObject("select pg_advisory_xact_lock(hashtextextended(?, 0))", Object.class,
        "llm.byok-catalog:" + organizationId);
  }

  /** {@inheritDoc} */
  @Override
  public List<CatalogProvider> listForCourse(UUID organizationId, UUID courseId) {
    return jdbc.query(SELECT + " and (course_cohort_id is null or course_cohort_id=?)" + ORDER,
        (rs, row) -> provider(rs), organizationId, courseId);
  }

  /** {@inheritDoc} */
  @Override
  public Optional<CatalogProvider> find(UUID organizationId, UUID id) {
    return jdbc.query(SELECT + " and id=?", (rs, row) -> provider(rs), organizationId, id).stream().findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public Optional<CatalogProvider> findActive(UUID organizationId, UUID courseOrNull, String provider) {
    return jdbc.query(SELECT + " and course_cohort_id is not distinct from ?::uuid and provider=?",
        (rs, row) -> provider(rs), organizationId, courseOrNull, provider).stream().findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public boolean existsActive(UUID organizationId, String provider) {
    return Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from llm.byok_provider"
        + " where removed_at is null and organization_id=? and provider=?)", Boolean.class, organizationId, provider));
  }

  /** {@inheritDoc} */
  @Override
  public CatalogProvider create(UUID organizationId, NewProvider fresh, UUID actor, Instant at) {
    UUID id = jdbc.queryForObject("insert into llm.byok_provider(organization_id,course_cohort_id,provider,label,"
        + "base_url,known_id,created_by,created_at) values(?,?,?,?,?,?,?,?) returning id", UUID.class,
        organizationId, fresh.courseCohortId(), fresh.provider(), fresh.label(), fresh.baseUrl(), fresh.knownId(),
        actor, Timestamp.from(at));
    return new CatalogProvider(id, organizationId, fresh.courseCohortId(), fresh.provider(), fresh.label(),
        fresh.baseUrl(), fresh.knownId(), actor, at);
  }

  /** {@inheritDoc} */
  @Override
  public boolean remove(UUID organizationId, UUID id, Instant at) {
    return jdbc.update("update llm.byok_provider set removed_at=? where id=? and organization_id=?"
        + " and removed_at is null", Timestamp.from(at), id, organizationId) > 0;
  }

  /** {@inheritDoc} */
  @Override
  public int countOrganization(UUID organizationId) {
    return count(organizationId, null);
  }

  /** {@inheritDoc} */
  @Override
  public int countCourse(UUID organizationId, UUID courseId) {
    return count(organizationId, courseId);
  }

  /** {@inheritDoc} */
  @Override
  public Map<UUID, Integer> modelCounts(UUID organizationId) {
    Map<UUID, Integer> counts = new HashMap<>();
    jdbc.query("select byok_provider_id,count(*) n from llm.model_deployments where organization_id=?"
        + " and byok_provider_id is not null and byok_course_cohort_id is null and state='ENABLED'"
        + " group by byok_provider_id", rs -> {
          counts.put(rs.getObject("byok_provider_id", UUID.class), rs.getInt("n"));
        }, organizationId);
    return counts;
  }

  private int count(UUID organizationId, UUID courseOrNull) {
    Integer found = jdbc.queryForObject("select count(*) from llm.byok_provider where removed_at is null"
        + " and organization_id=? and course_cohort_id is not distinct from ?::uuid", Integer.class,
        organizationId, courseOrNull);
    return found == null ? 0 : found;
  }

  private static CatalogProvider provider(ResultSet rs) throws SQLException {
    return new CatalogProvider(rs.getObject("id", UUID.class), rs.getObject("organization_id", UUID.class),
        rs.getObject("course_cohort_id", UUID.class), rs.getString("provider"), rs.getString("label"),
        rs.getString("base_url"), rs.getString("known_id"), rs.getObject("created_by", UUID.class),
        rs.getTimestamp("created_at").toInstant());
  }
}

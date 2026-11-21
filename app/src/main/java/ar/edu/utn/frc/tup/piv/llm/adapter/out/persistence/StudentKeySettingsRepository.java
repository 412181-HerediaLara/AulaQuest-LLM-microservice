package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentKeySettingsPort;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Interruptores de las keys de alumnos por organización y por proveedor. */
@Repository
public class StudentKeySettingsRepository implements StudentKeySettingsPort {
  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam plantilla JDBC */
  public StudentKeySettingsRepository(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** {@inheritDoc} */
  @Override
  public Optional<Settings> find(UUID organizationId) {
    return jdbc.query("select enabled,disabled_reason,updated_by,updated_at from llm.student_key_settings"
        + " where organization_id=?", (rs, row) -> {
          Timestamp updatedAt = rs.getTimestamp("updated_at");
          return new Settings(organizationId, rs.getBoolean("enabled"), rs.getString("disabled_reason"),
              rs.getObject("updated_by", UUID.class), updatedAt == null ? null : updatedAt.toInstant());
        }, organizationId).stream().findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public void save(Settings settings) {
    jdbc.update("insert into llm.student_key_settings(organization_id,enabled,disabled_reason,updated_by,updated_at)"
        + " values (?,?,?,?,?) on conflict (organization_id) do update set enabled=excluded.enabled,"
        + " disabled_reason=excluded.disabled_reason,updated_by=excluded.updated_by,"
        + " updated_at=excluded.updated_at", settings.organizationId(), settings.enabled(),
        settings.disabledReason(), settings.updatedBy(), Timestamp.from(settings.updatedAt()));
  }

  /** {@inheritDoc} */
  @Override
  public boolean teachersCanAdd(UUID organizationId) {
    return jdbc.queryForList("select teachers_can_add from llm.student_key_settings where organization_id=?",
        Boolean.class, organizationId).stream().anyMatch(Boolean.TRUE::equals);
  }

  /** {@inheritDoc} */
  @Override
  public void saveTeachersCanAdd(UUID organizationId, boolean allowed, UUID actor, Instant at) {
    // Sin fila previa, enabled=false equivale a no tener fila.
    jdbc.update("insert into llm.student_key_settings(organization_id,enabled,teachers_can_add,updated_by,"
        + "updated_at) values (?,false,?,?,?) on conflict (organization_id) do update set"
        + " teachers_can_add=excluded.teachers_can_add", organizationId, allowed, actor, Timestamp.from(at));
  }

  /** {@inheritDoc} */
  @Override
  public Map<String, Boolean> providers(UUID organizationId) {
    Map<String, Boolean> enabled = new HashMap<>();
    jdbc.query("select provider,enabled from llm.student_key_provider_setting where organization_id=?",
        rs -> {
          enabled.put(rs.getString("provider"), rs.getBoolean("enabled"));
        }, organizationId);
    return enabled;
  }

  /** {@inheritDoc} */
  @Override
  public void saveProvider(UUID organizationId, String provider, boolean enabled, UUID actor, Instant at) {
    jdbc.update("insert into llm.student_key_provider_setting"
        + "(organization_id,provider,enabled,updated_by,updated_at) values (?,?,?,?,?)"
        + " on conflict (organization_id,provider) do update set enabled=excluded.enabled,"
        + " updated_by=excluded.updated_by,updated_at=excluded.updated_at", organizationId, provider, enabled,
        actor, Timestamp.from(at));
  }
}

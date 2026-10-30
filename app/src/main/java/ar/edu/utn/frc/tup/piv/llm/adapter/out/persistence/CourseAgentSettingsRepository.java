package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentEnablementPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** {@link AgentEnablementPort} sobre {@code llm.course_agent_settings} (V64).
 * La fila es del curso y lleva su organización (V196): con multi-org encendido
 * se lee y se escribe solo dentro de la organización de la operación. */
@Repository
public class CourseAgentSettingsRepository implements AgentEnablementPort {
  // Con multi-org apagado el filtro llega null y no filtra, porque una fila
  // escrita sin dueño registrado puede no tener organización.
  /** Condición de organización de las lecturas. */
  private static final String ORGANIZATION_FILTER =
      " and organization_id is not distinct from coalesce(?::uuid, organization_id)";

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;
  /** Contexto de organización validado para la operación. */
  private final OrganizationScopeContext organizationScope;

  /** @param jdbcParam plantilla JDBC del datasource propio del servicio
   * @param organizationScopeParam contexto de organización de la operación */
  public CourseAgentSettingsRepository(
      JdbcTemplate jdbcParam, OrganizationScopeContext organizationScopeParam) {
    this.jdbc = jdbcParam;
    this.organizationScope = organizationScopeParam;
  }

  /** Un curso sin fila no tiene el agente habilitado.
   * @param courseCohortId curso-cohorte de la mención
   * @return el valor de {@code enabled}, o {@code false} sin fila */
  @Override
  public boolean isEnabled(UUID courseCohortId) {
    return courseCohortId != null
        && jdbc.query(
            "select enabled from llm.course_agent_settings where course_cohort_id = ?"
                + ORGANIZATION_FILTER,
            (rs, row) -> rs.getBoolean("enabled"),
            courseCohortId,
            organizationScope.organizationFilter())
            .stream()
            .findFirst()
            .orElse(false);
  }

  /** @param courseCohortId curso-cohorte
   * @return la configuración guardada, o vacía si el curso no tiene fila */
  @Override
  public Optional<Setting> setting(UUID courseCohortId) {
    return jdbc.query(
            "select enabled, updated_at, updated_by from llm.course_agent_settings"
                + " where course_cohort_id = ?" + ORGANIZATION_FILTER,
            (rs, row) -> new Setting(rs.getBoolean("enabled"),
                rs.getObject("updated_at", OffsetDateTime.class), rs.getString("updated_by")),
            courseCohortId,
            organizationScope.organizationFilter())
        .stream()
        .findFirst();
  }

  /** Habilita o deshabilita el agente en un curso. La organización sale del
   * contexto (el gate del curso la fija desde el dueño registrado); sin ella, el
   * trigger de V196 copia la del dueño si existe.
   * @param courseCohortId curso-cohorte
   * @param enabled si el agente queda habilitado
   * @param updatedBy quién hizo el cambio
   * @throws OrganizationScopeContext.OrganizationScopeUnavailableException si
   *     con multi-org encendido la fila es de otra organización */
  @Override
  public void save(UUID courseCohortId, boolean enabled, String updatedBy) {
    UUID organizationId = organizationScope.organizationForWrite();
    int rows = jdbc.update(
        "insert into llm.course_agent_settings"
            + " (course_cohort_id, enabled, updated_by, organization_id)"
            + " values (?, ?, ?, ?) on conflict (course_cohort_id) do update"
            + " set enabled = excluded.enabled, updated_by = excluded.updated_by,"
            + " updated_at = now()"
            + " where ?::uuid is null or course_agent_settings.organization_id is null"
            + " or course_agent_settings.organization_id = excluded.organization_id",
        courseCohortId,
        enabled,
        updatedBy,
        organizationId,
        organizationScope.organizationFilter());
    // Con multi-org encendido el upsert no pisa la fila de otra organización:
    // se corta con el 404 uniforme en vez de responder como si hubiera guardado.
    if (rows == 0) {
      throw new OrganizationScopeContext.OrganizationScopeUnavailableException();
    }
  }
}

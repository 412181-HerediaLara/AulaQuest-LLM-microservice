package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionFallbackPort;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** Persistencia de fallbacks por función de IA y auditoría de conmutación. */
@Repository
@SuppressWarnings("PMD.CommentSize")
public class FunctionFallbackRepository implements FunctionFallbackPort {

  /** Acceso JDBC a la base del servicio. */
  private final JdbcTemplate jdbc;

  /** Funciones admitidas como fallback; espeja el CHECK de
   * {@code llm.function_fallback_deployments.function}. */
  private static final Set<ModelFunction> FALLBACK_FUNCTIONS =
      EnumSet.of(
          ModelFunction.TUTOR,
          ModelFunction.EVALUATOR,
          ModelFunction.MODERATOR,
          ModelFunction.GENERATOR);

  /** @param jdbcParam plantilla JDBC del datasource del servicio. */
  public FunctionFallbackRepository(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** Obtiene despliegues de respaldo para una función por prioridad ascendente.
   * @param function función de IA.
   * @return lista ordenada de UUIDs de despliegues. */
  @Override
  public List<UUID> findFallbackDeployments(ModelFunction function) {
    return jdbc.query(
        """
        select model_deployment_id
        from llm.function_fallback_deployments
        where function = ?
        order by priority asc
        """,
        (rs, row) -> rs.getObject("model_deployment_id", UUID.class),
        key(function));
  }

  /** Reemplaza la lista ordenada de fallbacks para una función. Una función sin
   * cadena de respaldo se rechaza con {@code 400} en vez de llegar al motor y
   * devolver {@code 500} por violación del CHECK: {@code embedding} no pertenece
   * al CHECK de la tabla porque no tiene conmutación de proveedor posible.
   * @param function función a configurar.
   * @param deploymentIds lista ordenada de IDs de despliegue.
   * @throws IllegalArgumentException si la función no admite cadena de respaldo. */
  @Transactional
  public void updateFallbacks(ModelFunction function, List<UUID> deploymentIds) {
    if (function == null || !FALLBACK_FUNCTIONS.contains(function)) {
      throw new IllegalArgumentException(
          "La función "
              + (function == null ? "null" : function.name().toLowerCase(Locale.ROOT))
              + " no admite cadena de despliegue de respaldo");
    }
    jdbc.update("delete from llm.function_fallback_deployments where function = ?", key(function));
    if (deploymentIds == null || deploymentIds.isEmpty()) {
      return;
    }
    int priority = 1;
    for (UUID deploymentId : deploymentIds) {
      jdbc.update(
          """
          insert into llm.function_fallback_deployments (function, priority, model_deployment_id, created_at, updated_at)
          values (?, ?, ?, now(), now())
          """,
          key(function),
          priority++,
          deploymentId);
    }
  }

  /** Registra en la auditoría una conmutación de proveedor (D-90, D-91).
   * @param function función afectada.
   * @param direction FALLBACK o RECOVERY.
   * @param previousDeploymentId despliegue anterior.
   * @param newDeploymentId nuevo despliegue en uso.
   * @param reason motivo de la conmutación. */
  @Transactional
  @Override
  public void recordSwitch(
      ModelFunction function,
      String direction,
      UUID previousDeploymentId,
      UUID newDeploymentId,
      String reason) {
    jdbc.update(
        """
        insert into llm.provider_switch_audit (id, function, direction, previous_deployment_id, new_deployment_id, reason, occurred_at)
        values (?, ?, ?, ?, ?, ?, ?)
        """,
        UUID.randomUUID(),
        key(function),
        direction,
        previousDeploymentId,
        newDeploymentId,
        reason != null ? reason : "",
        Timestamp.from(Instant.now()));
  }

  /** Lista los registros de auditoría de conmutación para una función.
   * @param function función a consultar.
   * @return registros de auditoría. */
  public List<ProviderSwitchRecord> listSwitches(ModelFunction function) {
    return jdbc.query(
        """
        select id, function, direction, previous_deployment_id, new_deployment_id, reason, occurred_at
        from llm.provider_switch_audit
        where function = ?
        order by occurred_at desc
        """,
        (rs, row) ->
            new ProviderSwitchRecord(
                rs.getObject("id", UUID.class),
                rs.getString("function"),
                rs.getString("direction"),
                rs.getObject("previous_deployment_id", UUID.class),
                rs.getObject("new_deployment_id", UUID.class),
                rs.getString("reason"),
                rs.getTimestamp("occurred_at").toInstant()),
        key(function));
  }

  private String key(ModelFunction function) {
    return function.name().toLowerCase(Locale.ROOT);
  }

  /** Registro de conmutación de proveedor.
   * @param id identificador del registro.
   * @param function función de IA.
   * @param direction FALLBACK o RECOVERY.
   * @param previousDeploymentId despliegue saliente.
   * @param newDeploymentId despliegue entrante.
   * @param reason motivo.
   * @param occurredAt momento de la conmutación. */
  public record ProviderSwitchRecord(
      UUID id,
      String function,
      String direction,
      UUID previousDeploymentId,
      UUID newDeploymentId,
      String reason,
      Instant occurredAt) { }
}

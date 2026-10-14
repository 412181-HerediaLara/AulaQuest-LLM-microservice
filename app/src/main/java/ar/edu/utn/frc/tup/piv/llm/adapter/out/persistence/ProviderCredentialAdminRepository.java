package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort.LocalSecret;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort.SecretHandle;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort.VaultSecret;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Mantenimiento de credenciales de la maqueta de Proveedores LLM (ADR-027):
 * unicidad, edición, rotación, usos y modelos registrados por proveedor. */
@Repository
public class ProviderCredentialAdminRepository {
  /** Filas afectadas esperadas de un {@code update} puntual por id. */
  private static final int ONE_ROW = 1;

  /** Alcance de una credencial: el mismo curso, o global si es nulo. */
  private static final String SAME_SCOPE =
      " and coalesce(course_cohort_id,'00000000-0000-0000-0000-000000000000'::uuid)"
          + "=coalesce(?::uuid,'00000000-0000-0000-0000-000000000000'::uuid)";

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;

  /** Serializa configuración y capacidades en JSON. */
  private final ObjectMapper json;

  /** @param jdbcParam plantilla JDBC del datasource propio del servicio
   * @param jsonParam serializador JSON */
  public ProviderCredentialAdminRepository(JdbcTemplate jdbcParam, ObjectMapper jsonParam) {
    this.jdbc = jdbcParam;
    this.json = jsonParam;
  }

  /** @param courseCohortId curso del alcance, o {@code null} si es global
   * @param name nombre a buscar, sin distinguir mayúsculas
   * @param excludeId credencial que se está editando, o {@code null}
   * @return si otra credencial activa del alcance ya usa ese nombre */
  public boolean nameTaken(UUID courseCohortId, String name, UUID excludeId) {
    return Boolean.TRUE.equals(jdbc.queryForObject(
        "select exists(select 1 from llm.provider_credentials where state='ACTIVE' and lower(display_name)=lower(?)"
            + " and id is distinct from ?" + SAME_SCOPE + ")",
        Boolean.class, name.trim(), excludeId, courseCohortId));
  }

  /** @param courseCohortId curso del alcance, o {@code null} si es global
   * @param providerKey protocolo
   * @param baseUrl URL base, comparada sin la barra final
   * @param excludeId credencial que se está editando, o {@code null}
   * @return si otra credencial activa del alcance ya usa ese protocolo y URL */
  public boolean endpointTaken(UUID courseCohortId, String providerKey, String baseUrl, UUID excludeId) {
    return Boolean.TRUE.equals(jdbc.queryForObject(
        "select exists(select 1 from llm.provider_credentials where state='ACTIVE' and provider_key=?"
            + " and rtrim(public_configuration->>'baseUrl','/')=rtrim(?,'/') and id is distinct from ?"
            + SAME_SCOPE + ")",
        Boolean.class, providerKey, baseUrl.trim(), excludeId, courseCohortId));
  }

  /** @param id credencial activa
   * @param name nombre nuevo
   * @param configuration configuración pública nueva
   * @param actor usuario que la edita
   * @throws IllegalStateException si la credencial no está activa */
  public void updateDetails(UUID id, String name, Map<String, String> configuration, UUID actor) {
    requireOne(jdbc.update(
        "update llm.provider_credentials set display_name=?,public_configuration=cast(? as jsonb),"
            + "updated_at=now(),updated_by_user_id=? where id=? and state='ACTIVE'",
        name, write(configuration), actor, id));
  }

  /** Apunta a la key nueva (Vault; local solo en test) y borra la anterior.
   * @param id credencial activa
   * @param secret key nueva ya guardada
   * @param mask máscara de la key nueva
   * @param actor usuario que rota
   * @throws IllegalStateException si no está activa */
  public void rotate(UUID id, SecretHandle secret, String mask, UUID actor) {
    String set = "secret_mask=?,rotated_at=now(),updated_at=now(),updated_by_user_id=? where id=? and state='ACTIVE'";
    int updated = switch (secret) {
      case VaultSecret vault -> jdbc.update(
          "update llm.provider_credentials set secret_source='VAULT',secret_ref=?,secret_version=?,"
              + "encrypted_secrets=null,secret_nonce=null," + set,
          vault.path(), vault.version(), mask, actor, id);
      case LocalSecret local -> jdbc.update(
          "update llm.provider_credentials set secret_source='LOCAL',secret_ref=null,secret_version=null,"
              + "encrypted_secrets=?,secret_nonce=?," + set,
          local.encryptedSecrets(), local.nonce(), mask, actor, id);
    };
    requireOne(updated);
  }

  /** Archiva los modelos de una credencial que se quita, liberando sus lugares.
   * @param credentialId credencial que se quita */
  public void archiveModelsOf(UUID credentialId) {
    jdbc.update(
        "update llm.model_deployments set candidate_archived_at=now(),candidate_slot=null,calibration_target=false"
            + " where credential_id=? and candidate_archived_at is null",
        credentialId);
  }

  /** @param course curso
   * @return credenciales activas del curso, de la más vieja a la más nueva */
  public List<UUID> activeCredentialIds(UUID course) {
    return jdbc.queryForList(
        "select id from llm.provider_credentials where state='ACTIVE' and course_cohort_id=? order by created_at",
        UUID.class, course);
  }

  /** Qué funciones usan los modelos de la credencial (columna "Usado por").
   * @param credentialId credencial
   * @return usos ordenados por función y prioridad */
  public List<Usage> usages(UUID credentialId) {
    return jdbc.query(
        "select upper(f.function) fn,'principal' role,0 prio,d.id,d.model_id,null::uuid course"
            + " from llm.function_model_config f join llm.model_deployments d on d.id=f.model_deployment_id"
            + " where d.credential_id=?"
            + " union all select upper(b.function),'respaldo '||b.priority,b.priority,d.id,d.model_id,null"
            + " from llm.function_model_backups b join llm.model_deployments d on d.id=b.model_deployment_id"
            + " where d.credential_id=?"
            + " union all select 'EVALUATOR','candidato',9,d.id,d.model_id,null from llm.model_deployments d"
            + " where d.credential_id=? and d.calibration_target and d.candidate_archived_at is null"
            + " union all select upper(f.function),'principal',0,d.id,d.model_id,f.course_cohort_id"
            + " from llm.course_function_model_config f join llm.model_deployments d on d.id=f.model_deployment_id"
            + " where d.credential_id=?"
            + " union all select upper(b.function),'respaldo '||b.priority,b.priority,d.id,d.model_id,"
            + "b.course_cohort_id from llm.course_function_model_backups b"
            + " join llm.model_deployments d on d.id=b.model_deployment_id where d.credential_id=?"
            + " order by course nulls first,fn,prio",
        (rs, row) -> new Usage(
            rs.getString("fn"), rs.getString("role"), rs.getObject("id", UUID.class), rs.getString("model_id"),
            rs.getObject("course", UUID.class)),
        credentialId, credentialId, credentialId, credentialId, credentialId);
  }

  /** @param deploymentId modelo registrado
   * @return funciones que lo usan como principal o respaldo */
  public List<String> deploymentUsages(UUID deploymentId) {
    return jdbc.queryForList(
        "select upper(function)||' · principal' from llm.function_model_config where model_deployment_id=?"
            + " union all select upper(function)||' · respaldo '||priority from llm.function_model_backups"
            + " where model_deployment_id=?"
            + " union all select upper(function)||' · principal · curso '||course_cohort_id"
            + " from llm.course_function_model_config where model_deployment_id=?"
            + " union all select upper(function)||' · respaldo '||priority||' · curso '||course_cohort_id"
            + " from llm.course_function_model_backups where model_deployment_id=? order by 1",
        String.class, deploymentId, deploymentId, deploymentId, deploymentId);
  }

  /** @param credentialId credencial
   * @return modelos registrados (no archivados), del más viejo al más nuevo */
  public List<Model> models(UUID credentialId) {
    return jdbc.query(
        "select id,model_id,coalesce(capabilities->>'kind','chat') kind from llm.model_deployments"
            + " where credential_id=? and candidate_archived_at is null order by created_at,model_id",
        (rs, row) -> new Model(rs.getObject("id", UUID.class), rs.getString("model_id"), rs.getString("kind")),
        credentialId);
  }

  /** Registra un modelo del proveedor sin ocupar las tarjetas del evaluador.
   * @param credentialId credencial activa
   * @param providerKey protocolo de la credencial
   * @param modelId modelo del proveedor
   * @param kind {@code chat} o {@code embedding}
   * @return el modelo registrado */
  public Model register(UUID credentialId, String providerKey, String modelId, String kind) {
    UUID id = UUID.randomUUID();
    jdbc.update(
        "insert into llm.model_deployments(id,credential_id,provider_key,adapter_version,model_id,model_version,"
            + "capabilities,evaluator_state) values(?,?,?,'1',?,'provider-managed',cast(? as jsonb),'CANDIDATE')",
        id, credentialId, providerKey, modelId, write(Map.of("kind", kind)));
    return new Model(id, modelId, kind);
  }

  /** @param deploymentId modelo registrado
   * @return la credencial dueña, o {@code null} si no existe o está archivado */
  public UUID credentialOf(UUID deploymentId) {
    return jdbc.query(
            "select credential_id from llm.model_deployments where id=? and candidate_archived_at is null",
            (rs, row) -> rs.getObject("credential_id", UUID.class), deploymentId)
        .stream().findFirst().orElse(null);
  }

  private void requireOne(int updated) {
    if (updated != ONE_ROW) {
      throw new IllegalStateException("La credencial no está activa");
    }
  }

  private String write(Object value) {
    try {
      return json.writeValueAsString(value);
    } catch (JsonProcessingException exception) {
      throw new IllegalStateException("No se pudo serializar la configuración", exception);
    }
  }

  /** @param function función, por ejemplo {@code TUTOR}
   * @param role {@code principal}, {@code respaldo N} o {@code candidato}
   * @param deploymentId modelo registrado
   * @param modelId modelo del proveedor
   * @param courseCohortId curso que lo usa, o {@code null} si es global */
  public record Usage(String function, String role, UUID deploymentId, String modelId, UUID courseCohortId) { }

  /** @param id modelo registrado
   * @param modelId modelo del proveedor
   * @param kind {@code chat} o {@code embedding} */
  public record Model(UUID id, String modelId, String kind) { }
}

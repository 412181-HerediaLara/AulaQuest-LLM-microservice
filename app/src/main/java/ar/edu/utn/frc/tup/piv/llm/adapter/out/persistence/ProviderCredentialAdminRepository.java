package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialAdminPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort.LocalSecret;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort.SecretHandle;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort.VaultSecret;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Adaptador JDBC de mantenimiento de credenciales (ADR-027). */
@Repository
public class ProviderCredentialAdminRepository implements ProviderCredentialAdminPort {
  /** Filas afectadas esperadas de un {@code update} puntual por id. */
  private static final int ONE_ROW = 1;

  /** Alcance de una credencial: el mismo curso, o global si es nulo. Las keys de
   * un docente ("Mis keys") tienen su propio alcance y no chocan con las
   * globales. */
  private static final String SAME_SCOPE =
      " and owner_user_id is null and coalesce(course_cohort_id,'00000000-0000-0000-0000-000000000000'::uuid)"
          + "=coalesce(?::uuid,'00000000-0000-0000-0000-000000000000'::uuid)";

  /** El alcance global es de cada organización: dos pueden usar el mismo nombre,
   * y chocar revelaría que la otra ya lo tiene. Un curso ya pertenece a una sola. */
  private static final String SAME_ORGANIZATION = " and organization_id=?::uuid";

  /** Una key por id solo se toca desde su organización, también las personales:
   * una organización no ve ni usa las keys USER de otra. Una personal que
   * todavía no tiene organización (la completa el backfill de V259) la puede
   * tocar su dueño, y el servicio comprueba que sea de quien llama. */
  private static final String OWN_KEY =
      " and (organization_id=? or (scope='USER' and organization_id is null))";

  /** Funciones globales de la organización de la llamada. */
  private static final String OWN_FUNCTION = " and f.organization_id=?";

  /** Funciones de los cursos de la organización de la llamada. */
  private static final String OWN_COURSE =
      " and f.course_cohort_id in (select course_id from llm.course_organizations where organization_id=?)";

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;

  /** Serializa configuración y capacidades en JSON. */
  private final ObjectMapper json;

  /** Organización del request, dueña de las keys globales. */
  private final OrganizationScopeContext organizations;

  /** @param jdbcParam plantilla JDBC del datasource propio del servicio
   * @param jsonParam serializador JSON
   * @param organizationsParam organización del request */
  public ProviderCredentialAdminRepository(
      JdbcTemplate jdbcParam, ObjectMapper jsonParam, OrganizationScopeContext organizationsParam) {
    this.jdbc = jdbcParam;
    this.json = jsonParam;
    this.organizations = organizationsParam;
  }

  /** @param courseCohortId curso del alcance, o {@code null} si es global
   * @param name nombre a buscar, sin distinguir mayúsculas
   * @param excludeId credencial que se está editando, o {@code null}
   * @return si otra credencial activa del alcance ya usa ese nombre */
  @Override
  public boolean nameTaken(UUID courseCohortId, String name, UUID excludeId) {
    return Boolean.TRUE.equals(jdbc.queryForObject(
        "select exists(select 1 from llm.provider_credentials where state='ACTIVE' and lower(display_name)=lower(?)"
            + " and id is distinct from ?" + SAME_SCOPE + SAME_ORGANIZATION + ")",
        Boolean.class, name.trim(), excludeId, courseCohortId,
        organizations.organizationFilter()));
  }

  /** @param id credencial activa
   * @param name nombre nuevo
   * @param configuration configuración pública nueva
   * @param actor usuario que la edita
   * @throws CodedException si la credencial no está activa (409) */
  @Override
  public void updateDetails(UUID id, String name, Map<String, String> configuration, UUID actor) {
    requireOne(id, jdbc.update(
        "update llm.provider_credentials set display_name=?,public_configuration=cast(? as jsonb),"
            + "updated_at=now(),updated_by_user_id=? where id=? and state='ACTIVE'" + OWN_KEY,
        name, write(configuration), actor, id, organizations.organizationFilter()));
  }

  /** Apunta a la key nueva (Vault; local solo en test) y borra la anterior.
   * @param id credencial activa
   * @param secret key nueva ya guardada
   * @param mask máscara de la key nueva
   * @param actor usuario que rota
   * @throws CodedException si no está activa (409) */
  @Override
  public void rotate(UUID id, SecretHandle secret, String mask, UUID actor) {
    String set = "secret_mask=?,rotated_at=now(),updated_at=now(),updated_by_user_id=? where id=? and state='ACTIVE'"
        + OWN_KEY;
    UUID organization = organizations.organizationFilter();
    int updated = switch (secret) {
      case VaultSecret vault -> jdbc.update(
          "update llm.provider_credentials set secret_source='VAULT',secret_ref=?,secret_version=?,"
              + "encrypted_secrets=null,secret_nonce=null," + set,
          vault.path(), vault.version(), mask, actor, id, organization);
      case LocalSecret local -> jdbc.update(
          "update llm.provider_credentials set secret_source='LOCAL',secret_ref=null,secret_version=null,"
              + "encrypted_secrets=?,secret_nonce=?," + set,
          local.encryptedSecrets(), local.nonce(), mask, actor, id, organization);
    };
    requireOne(id, updated);
  }

  /** Archiva los modelos de una credencial que se quita, liberando sus lugares.
   * @param credentialId credencial que se quita */
  @Override
  public void archiveModelsOf(UUID credentialId) {
    jdbc.update(
        "update llm.model_deployments set candidate_archived_at=now(),candidate_slot=null,calibration_target=false"
            + " where credential_id=? and candidate_archived_at is null",
        credentialId);
  }

  /** @param owner docente dueño
   * @param name nombre visible a comprobar
   * @param excludeId credencial que se edita, o {@code null} en un alta
   * @return si el docente ya tiene una key activa con ese nombre */
  @Override
  public boolean ownerNameTaken(UUID owner, String name, UUID excludeId) {
    return Boolean.TRUE.equals(jdbc.queryForObject(
        "select exists(select 1 from llm.provider_credentials where state='ACTIVE' and lower(display_name)=lower(?)"
            + " and id is distinct from ? and owner_user_id=? and scope='USER')",
        Boolean.class, name.trim(), excludeId, owner));
  }

  /** @param owner docente dueño
   * @return sus keys activas ("Mis keys"), de la más vieja a la más nueva */
  @Override
  public List<UUID> ownedCredentialIds(UUID owner) {
    return jdbc.queryForList(
        "select id from llm.provider_credentials where state='ACTIVE' and owner_user_id=? and scope='USER'"
            + " and (organization_id=? or organization_id is null) order by created_at",
        UUID.class, owner, organizations.organizationFilter());
  }

  /** @param course curso
   * @return credenciales activas del curso, de la más vieja a la más nueva */
  @Override
  public List<UUID> activeCredentialIds(UUID course) {
    return jdbc.queryForList(
        "select id from llm.provider_credentials where state='ACTIVE' and course_cohort_id=? order by created_at",
        UUID.class, course);
  }

  /** Qué funciones de la organización de la llamada usan los modelos de la
   * credencial (columna "Usado por"). Lo que otra organización haya asignado
   * no aparece: revelaría sus funciones y cursos.
   * @param credentialId credencial
   * @return usos ordenados por función y prioridad */
  @Override
  public List<Usage> usages(UUID credentialId) {
    UUID organization = organizations.organizationFilter();
    return jdbc.query(
        "select upper(f.function) fn,'principal' role,0 prio,d.id,d.model_id,null::uuid course"
            + " from llm.function_model_config f join llm.model_deployments d on d.id=f.model_deployment_id"
            + " where d.credential_id=?" + OWN_FUNCTION
            + " union all select upper(f.function),'respaldo '||f.priority,f.priority,d.id,d.model_id,null"
            + " from llm.function_model_backups f join llm.model_deployments d on d.id=f.model_deployment_id"
            + " where d.credential_id=?" + OWN_FUNCTION
            + " union all select 'EVALUATOR','candidato',9,d.id,d.model_id,null from llm.model_deployments d"
            + " where d.credential_id=? and d.calibration_target and d.candidate_archived_at is null"
            + " union all select upper(f.function),'principal',0,d.id,d.model_id,f.course_cohort_id"
            + " from llm.course_function_model_config f join llm.model_deployments d on d.id=f.model_deployment_id"
            + " where d.credential_id=?" + OWN_COURSE
            + " union all select upper(f.function),'respaldo '||f.priority,f.priority,d.id,d.model_id,"
            + "f.course_cohort_id from llm.course_function_model_backups f"
            + " join llm.model_deployments d on d.id=f.model_deployment_id where d.credential_id=?" + OWN_COURSE
            // El evaluador anterior rige mientras el nuevo del curso espera
            // calibración:
            // quitar su credencial dejaría al curso sin evaluador.
            + " union all select upper(f.function),'anterior',8,d.id,d.model_id,f.course_cohort_id"
            + " from llm.course_function_model_config f join llm.model_deployments d"
            + " on d.id=f.previous_model_deployment_id"
            + " where d.credential_id=? and f.activation_state<>'ACTIVE'" + OWN_COURSE
            + " order by course nulls first,fn,prio",
        (rs, row) -> new Usage(
            rs.getString("fn"), rs.getString("role"), rs.getObject("id", UUID.class), rs.getString("model_id"),
            rs.getObject("course", UUID.class)),
        credentialId, organization, credentialId, organization, credentialId, credentialId, organization,
        credentialId, organization, credentialId, organization);
  }

  /** @param deploymentId modelo registrado
   * @return funciones de la organización de la llamada que lo usan:
   *     principal, respaldo o anterior de un curso en calibración */
  @Override
  public List<String> deploymentUsages(UUID deploymentId) {
    UUID organization = organizations.organizationFilter();
    return jdbc.queryForList(
        "select upper(function)||' · principal' from llm.function_model_config f where model_deployment_id=?"
            + OWN_FUNCTION
            + " union all select upper(function)||' · respaldo '||priority from llm.function_model_backups f"
            + " where model_deployment_id=?" + OWN_FUNCTION
            + " union all select upper(function)||' · principal · curso '||course_cohort_id"
            + " from llm.course_function_model_config f where model_deployment_id=?" + OWN_COURSE
            + " union all select upper(function)||' · respaldo '||priority||' · curso '||course_cohort_id"
            + " from llm.course_function_model_backups f where model_deployment_id=?" + OWN_COURSE
            // Con un evaluador nuevo pendiente de calibración rige el anterior
            // (FunctionModelConfigRepository): quitarlo dejaría al curso sin el
            // que usa.
            + " union all select upper(function)||' · anterior · curso '||course_cohort_id"
            + " from llm.course_function_model_config f where previous_model_deployment_id=?"
            + " and activation_state<>'ACTIVE'" + OWN_COURSE + " order by 1",
        String.class, deploymentId, organization, deploymentId, organization, deploymentId, organization,
        deploymentId, organization, deploymentId, organization);
  }

  /** @param credentialId credencial
   * @return modelos registrados (no archivados, o archivados como candidato pero
   *     asignados a una función), del más viejo al más nuevo */
  @Override
  public List<Model> models(UUID credentialId) {
    // Archivar un candidato a evaluador no lo saca de la función que lo usa: el
    // runtime lo sigue invocando, así que la tarjeta tiene que mostrarlo. Con
    // un
    // evaluador de curso pendiente de calibración rige el anterior
    // (FunctionModelConfigRepository), que también está en uso.
    return modelsWhere(" and (d.candidate_archived_at is null or d.id in ("
        + "select model_deployment_id from llm.function_model_config"
        + " union select model_deployment_id from llm.function_model_backups"
        + " union select model_deployment_id from llm.course_function_model_config"
        + " union select previous_model_deployment_id from llm.course_function_model_config"
        + " where activation_state<>'ACTIVE' and previous_model_deployment_id is not null"
        + " union select model_deployment_id from llm.course_function_model_backups))", credentialId);
  }

  /** @param credentialId credencial
   * @return modelos no archivados, del más viejo al más nuevo */
  @Override
  public List<Model> liveModels(UUID credentialId) {
    return modelsWhere(" and d.candidate_archived_at is null", credentialId);
  }

  private List<Model> modelsWhere(String filter, UUID credentialId) {
    return jdbc.query(
        "select d.id,d.model_id,coalesce(d.capabilities->>'kind','chat') kind,"
            + " case when jsonb_typeof(d.capabilities->'context_window_tokens')='number'"
            + " and (d.capabilities->>'context_window_tokens')::numeric>=1024"
            + " then case when d.capabilities->>'source'='MANUAL' then 'MANUAL' else 'PROVIDER' end"
            + " end limits_source from llm.model_deployments d"
            + " where credential_id=?" + filter + " order by d.created_at,d.model_id",
        (rs, row) -> new Model(rs.getObject("id", UUID.class), rs.getString("model_id"), rs.getString("kind"),
            rs.getString("limits_source")),
        credentialId);
  }

  /** Registra un modelo del proveedor sin ocupar las tarjetas del evaluador.
   * @param credentialId credencial activa
   * @param providerKey protocolo de la credencial
   * @param modelId modelo del proveedor
   * @param kind {@code chat}, {@code embedding} o {@code moderation}
   * @return el modelo registrado */
  @Override
  public Model register(UUID credentialId, String providerKey, String modelId, String kind) {
    UUID id = UUID.randomUUID();
    jdbc.update(
        "insert into llm.model_deployments(id,credential_id,provider_key,adapter_version,model_id,model_version,"
            + "capabilities,evaluator_state) values(?,?,?,'1',?,'provider-managed',cast(? as jsonb),'CANDIDATE')",
        id, credentialId, providerKey, modelId, write(Map.of("kind", kind)));
    return new Model(id, modelId, kind);
  }

  /** @param deploymentId modelo registrado
   * @return la credencial dueña, aunque esté archivado, o {@code null} si no existe */
  @Override
  public UUID credentialOf(UUID deploymentId) {
    // Incluye los archivados: uno que una función todavía usa se lista en la
    // tarjeta y quitarlo tiene que responder con sus usos, no "no existe".
    return jdbc.query(
            "select credential_id from llm.model_deployments where id=?",
            (rs, row) -> rs.getObject("credential_id", UUID.class), deploymentId)
        .stream().findFirst().orElse(null);
  }

  /** {@inheritDoc} */
  @Override
  public Optional<PreviousRequestLimit> replaceMaxRequestTokens(UUID deploymentId, Integer maxRequestTokens) {
    // One statement: the previous value comes from the row locked by the
    // update. A deployment without a limit returns a row whose value is NULL,
    // which is not the same as no row (the deployment does not exist).
    return jdbc.query(
        "with previous as (select id, max_request_tokens from llm.model_deployments where id=? for update)"
            + " update llm.model_deployments d set max_request_tokens=? from previous p where d.id=p.id"
            + " returning p.max_request_tokens",
        rs -> rs.next()
            ? Optional.of(new PreviousRequestLimit(rs.getObject(1, Integer.class)))
            : Optional.<PreviousRequestLimit>empty(),
        deploymentId, maxRequestTokens);
  }

  private void requireOne(UUID id, int updated) {
    if (updated != ONE_ROW) {
      throw new CodedException(
          CatalogCodes.LLM_CREDENTIAL_NOT_ACTIVE,
          "La credencial no está activa",
          Map.of("credentialId", id));
    }
  }

  private String write(Object value) {
    try {
      return json.writeValueAsString(value);
    } catch (JsonProcessingException exception) {
      throw new IllegalStateException("No se pudo serializar la configuración", exception);
    }
  }

}

package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort.LocalSecret;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort.SecretHandle;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort.VaultSecret;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.RetentionClass;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** Keys propias de los alumnos: la fila de {@code student_assistant_key} y su
 * credencial con alcance STUDENT en {@code provider_credentials}. Nunca lee ni
 * escribe la key en claro. */
@Repository
public class StudentAssistantKeyRepository implements StudentAssistantKeyPort {
  /** Columna del alumno. */
  private static final String STUDENT_ID = "student_id";
  /** Columnas de la key, con la máscara de su credencial. */
  private static final String SELECT =
      "select k.id,k.organization_id,k.student_id,k.provider,k.credential_id,k.status,k.last_failure_reason,"
          + "k.last_failure_at,k.consent_version,k.consent_accepted_at,k.created_at,k.rotated_at,k.last_used_at,"
          + "c.secret_mask,k.priority,k.consecutive_failures,k.secret_version,k.suspended_at"
          + " from llm.student_assistant_key k join llm.provider_credentials c on c.id=k.credential_id";

  /** Razón por la que una key en enfriamiento vuelve a probarse. */
  private static final String QUOTA_REASON = "STUDENT_KEY_QUOTA";

  /** Horas que dura la ventana fija de las acciones contadas. */
  private static final int WINDOW_HOURS = 1;

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;

  /** Serializa la configuración pública. */
  private final ObjectMapper json;

  /** Fallas seguidas que suspenden una key. */
  private final int suspendAfterFailures;

  /** @param jdbcParam plantilla JDBC
   * @param jsonParam serializador JSON
   * @param suspendAfterParam fallas seguidas que suspenden una key */
  public StudentAssistantKeyRepository(JdbcTemplate jdbcParam, ObjectMapper jsonParam,
      @Value("${llm.student-keys.suspend-after-failures:5}") int suspendAfterParam) {
    this.jdbc = jdbcParam;
    this.json = jsonParam;
    this.suspendAfterFailures = Math.max(1, suspendAfterParam);
  }

  /** {@inheritDoc} */
  @Override
  public List<StoredKey> list(UUID organizationId, UUID studentId) {
    return jdbc.query(SELECT + " where k.organization_id=? and k.student_id=? order by k.priority",
        mapper(), organizationId, studentId);
  }

  /** {@inheritDoc} */
  @Override
  public Optional<StoredKey> find(UUID organizationId, UUID studentId, String provider) {
    return jdbc.query(SELECT + " where k.organization_id=? and k.student_id=? and k.provider=?",
        mapper(), organizationId, studentId, provider).stream().findFirst();
  }

  /** {@inheritDoc} */
  @Override
  @Transactional
  public void insert(NewKey key) {
    NewCredential credential = key.credential();
    SecretColumns columns = SecretColumns.of(credential.secret());
    jdbc.update(
        "insert into llm.provider_credentials(id,provider_key,display_name,public_configuration,encrypted_secrets,"
            + "secret_nonce,secret_mask,created_by_user_id,scope,course_cohort_id,secret_source,secret_ref,"
            + "secret_version,owner_user_id,organization_id)"
            + " values(?,?,?,cast(? as jsonb),?,?,?,?,cast('STUDENT' as llm.provider_credential_scope),null,"
            + "cast(? as llm.provider_secret_source),?,?,?,?)",
        credential.id(), credential.providerKey(), credential.displayName(), write(credential.configuration()),
        columns.encrypted(), columns.nonce(), credential.mask(), key.studentId(), columns.source(), columns.ref(),
        columns.version(), key.studentId(), key.organizationId());
    jdbc.update(
        "insert into llm.student_assistant_key(id,organization_id,student_id,provider,credential_id,status,"
            + "consent_version,consent_accepted_at,created_at,priority) values(?,?,?,?,?,'ACTIVE',?,?,?,"
            + "(select coalesce(max(priority),0)+1 from llm.student_assistant_key where organization_id=?"
            + " and student_id=?))",
        key.id(), key.organizationId(), key.studentId(), key.provider(), credential.id(), key.consentVersion(),
        Timestamp.from(key.now()), Timestamp.from(key.now()), key.organizationId(), key.studentId());
  }

  /** {@inheritDoc} */
  @Override
  public void markRotated(UUID keyId, String consentVersion, Instant now) {
    jdbc.update(
        "update llm.student_assistant_key set status='ACTIVE',last_failure_reason=null,last_failure_at=null,"
            + "consecutive_failures=0,suspended_at=null,secret_version=secret_version+1,"
            + "consent_version=?,consent_accepted_at=?,rotated_at=? where id=?",
        consentVersion, Timestamp.from(now), Timestamp.from(now), keyId);
  }

  /** {@inheritDoc} */
  @Override
  @Transactional
  public boolean delete(UUID keyId) {
    var owners = jdbc.queryForList(
        "select credential_id,organization_id,student_id from llm.student_assistant_key where id=?", keyId);
    List<UUID> credentials = owners.stream().map(row -> (UUID) row.get("credential_id")).toList();
    jdbc.update("delete from llm.student_assistant_key where id=?", keyId);
    for (var owner : owners) {
      jdbc.update("update llm.student_assistant_key set priority=1 where organization_id=? and student_id=?"
          + " and priority=2 and not exists (select 1 from llm.student_assistant_key where organization_id=?"
          + " and student_id=? and priority=1)", owner.get("organization_id"), owner.get(STUDENT_ID),
          owner.get("organization_id"), owner.get(STUDENT_ID));
    }
    for (UUID credential : credentials) {
      jdbc.update("delete from llm.credential_economic_availability where credential_id=?", credential);
      jdbc.update("delete from llm.provider_credentials where id=? and scope='STUDENT'", credential);
    }
    return !credentials.isEmpty();
  }

  /** {@inheritDoc} */
  @Override
  public Optional<UsableKey> findUsable(UUID organizationId, UUID studentId, Collection<String> providers,
      Instant quotaRetryBefore) {
    if (providers.isEmpty()) {
      return Optional.empty();
    }
    List<Object> args = new ArrayList<>(List.of(organizationId, studentId));
    args.addAll(providers);
    args.add(QUOTA_REASON);
    args.add(Timestamp.from(quotaRetryBefore));
    String sql = "select k.id,k.credential_id,k.provider,c.provider_key from llm.student_assistant_key k"
        + " join llm.provider_credentials c on c.id=k.credential_id"
        + " where k.organization_id=? and k.student_id=? and k.provider in (" + placeholders(providers.size()) + ")"
        + " and c.state='ACTIVE' and c.scope='STUDENT' and (k.status='ACTIVE'"
        + " or (k.status='FAILING' and k.last_failure_reason=? and k.last_failure_at<=?))"
        + " order by (k.status='ACTIVE') desc,k.priority limit 1";
    return jdbc.query(sql, (rs, row) -> new UsableKey(rs.getObject("id", UUID.class),
        rs.getObject("credential_id", UUID.class), rs.getString("provider"), rs.getString("provider_key")),
        args.toArray()).stream().findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public boolean ownsCredential(UUID organizationId, UUID studentId, UUID credentialId) {
    Integer found = jdbc.queryForObject("select count(*) from llm.student_assistant_key where organization_id=?"
        + " and student_id=? and credential_id=?", Integer.class, organizationId, studentId, credentialId);
    return found != null && found > 0;
  }

  /** {@inheritDoc} */
  @Override
  public void recordFailure(UUID credentialId, String reason, Instant at) {
    jdbc.update("update llm.student_assistant_key set last_failure_reason=?,last_failure_at=?,"
        + "consecutive_failures=consecutive_failures+1," + suspendWhenReached("status") + " where credential_id=?",
        reason, Timestamp.from(at), suspendAfterFailures, Timestamp.from(at), suspendAfterFailures, credentialId);
  }

  /** {@inheritDoc} */
  @Override
  public void markFailing(UUID credentialId, String reason, Instant at) {
    jdbc.update("update llm.student_assistant_key set last_failure_reason=?,last_failure_at=?,"
        + "consecutive_failures=consecutive_failures+1," + suspendWhenReached("'FAILING'")
        + " where credential_id=?", reason, Timestamp.from(at), suspendAfterFailures, Timestamp.from(at),
        suspendAfterFailures, credentialId);
  }

  /** {@inheritDoc} */
  @Override
  public void markActive(UUID credentialId) {
    jdbc.update("update llm.student_assistant_key set status='ACTIVE',last_failure_reason=null,"
        + "last_failure_at=null,consecutive_failures=0,suspended_at=null where credential_id=?", credentialId);
  }

  /** {@inheritDoc} */
  @Override
  public void touchLastUsed(UUID credentialId, Instant at) {
    jdbc.update("update llm.student_assistant_key set last_used_at=? where credential_id=?",
        Timestamp.from(at), credentialId);
  }

  /** {@inheritDoc} */
  @Override
  public List<KeyStatus> statusesOf(UUID organizationId, Collection<UUID> studentIds) {
    if (studentIds.isEmpty()) {
      return List.of();
    }
    List<Object> args = new ArrayList<>(List.of(organizationId));
    args.addAll(studentIds);
    return jdbc.query("select student_id,provider,status from llm.student_assistant_key where organization_id=?"
        + " and student_id in (" + placeholders(studentIds.size()) + ")",
        (rs, row) -> new KeyStatus(rs.getObject(STUDENT_ID, UUID.class), rs.getString("provider"),
            rs.getString("status")), args.toArray());
  }

  /** {@inheritDoc} */
  @Override
  public ProviderImpact providerImpact(UUID organizationId, Collection<UUID> studentIds, String provider) {
    if (studentIds.isEmpty()) {
      return new ProviderImpact(0, 0);
    }
    List<Object> args = new ArrayList<>(List.of(organizationId, provider));
    args.addAll(studentIds);
    return jdbc.queryForObject("select count(*) filter (where priority=1) as primary_count,"
        + " count(*) filter (where priority>1) as backup_count from llm.student_assistant_key"
        + " where organization_id=? and provider=? and student_id in (" + placeholders(studentIds.size()) + ")",
        (rs, row) -> new ProviderImpact(rs.getInt("primary_count"), rs.getInt("backup_count")), args.toArray());
  }

  /** {@inheritDoc} */
  @Override
  public Set<UUID> enabledDeployments(UUID organizationId, String function, Collection<UUID> deploymentIds) {
    if (deploymentIds.isEmpty()) {
      return Set.of();
    }
    List<Object> args = new ArrayList<>(List.of(organizationId));
    args.addAll(deploymentIds);
    String flag = "tutor".equals(function) ? "b.tutor_enabled" : "b.code_agent_enabled";
    return new HashSet<>(jdbc.queryForList("select b.deployment_id from llm.byok_enabled_model b"
        + " join llm.model_deployments d on d.id=b.deployment_id"
        + " left join llm.provider_credentials c on c.id=d.credential_id"
        + " left join llm.byok_provider p on p.id=d.byok_provider_id and p.removed_at is null"
        + " where b.organization_id=? and b.deployment_id in (" + placeholders(deploymentIds.size()) + ")"
        + " and " + flag + " and d.state='ENABLED' and d.candidate_archived_at is null"
        + " and ((d.credential_id is null and d.provider_key='chatgpt-codex' and d.organization_id=?)"
        + " or (c.id is not null and c.state='ACTIVE')"
        // El curso ya filtró sus fijados: basta que el proveedor siga vigente.
        + " or (p.id is not null and d.organization_id=?))",
        UUID.class, java.util.stream.Stream.concat(args.stream(), java.util.stream.Stream.of(organizationId, organizationId))
            .toArray()));
  }

  /** {@inheritDoc} */
  @Override
  public Map<UUID, ModelRetention> retentionOf(UUID organizationId, Collection<UUID> deploymentIds) {
    if (deploymentIds.isEmpty()) {
      return Map.of();
    }
    List<Object> args = new ArrayList<>(List.of(organizationId));
    args.addAll(deploymentIds);
    Map<UUID, ModelRetention> found = new HashMap<>();
    jdbc.query("select b.deployment_id,b.retention_class,b.accepted_for_assisted_levels,"
        + "coalesce(c.provider_key,d.provider_key) provider_key,"
        + "coalesce(c.public_configuration->>'baseUrl',p.base_url) base_url from llm.byok_enabled_model b"
        + " join llm.model_deployments d on d.id=b.deployment_id"
        + " left join llm.provider_credentials c on c.id=d.credential_id"
        + " left join llm.byok_provider p on p.id=d.byok_provider_id and p.removed_at is null"
        + " where b.organization_id=? and b.deployment_id in (" + placeholders(deploymentIds.size()) + ")",
        rs -> {
          // Sin retención declarada vale la derivada del host.
          RetentionClass declared = RetentionClass.parse(rs.getString("retention_class"));
          RetentionClass retention = declared != null ? declared
              : RetentionClass.defaultFor(rs.getString("provider_key"), rs.getString("base_url"));
          found.put(rs.getObject("deployment_id", UUID.class),
              new ModelRetention(retention, rs.getBoolean("accepted_for_assisted_levels")));
        }, args.toArray());
    return found;
  }

  /** {@inheritDoc} */
  @Override
  public boolean consumeAction(UUID organizationId, UUID studentId, String action, Instant windowStart, int limit) {
    jdbc.update("delete from llm.student_key_action_count where organization_id=? and student_id=?"
        + " and window_start<?", organizationId, studentId,
        Timestamp.from(windowStart.minus(WINDOW_HOURS, ChronoUnit.HOURS)));
    return jdbc.update("insert into llm.student_key_action_count(organization_id,student_id,action,window_start,count)"
        + " values(?,?,?,?,1) on conflict (organization_id,student_id,action,window_start) do update"
        + " set count=llm.student_key_action_count.count+1 where llm.student_key_action_count.count<?",
        organizationId, studentId, action, Timestamp.from(windowStart), limit) > 0;
  }

  /** {@inheritDoc} */
  @Override
  @Transactional
  public void reorder(UUID organizationId, UUID studentId, List<String> providers) {
    jdbc.update("update llm.student_assistant_key set priority=priority+100 where organization_id=?"
        + " and student_id=?", organizationId, studentId);
    int position = 1;
    for (String provider : providers) {
      jdbc.update("update llm.student_assistant_key set priority=? where organization_id=? and student_id=?"
          + " and provider=?", position++, organizationId, studentId, provider);
    }
    List<UUID> rest = jdbc.queryForList("select id from llm.student_assistant_key where organization_id=?"
        + " and student_id=? and priority>100 order by priority", UUID.class, organizationId, studentId);
    for (UUID id : rest) {
      jdbc.update("update llm.student_assistant_key set priority=? where id=?", position++, id);
    }
  }

  /** Suspende al llegar al máximo de fallas seguidas, sin pisar el momento de
   * una suspendida. El SQL pide el máximo, el momento y el máximo.
   * @param otherwise lo que queda en {@code status} si no se llegó al máximo
   * @return fragmento SQL de la asignación */
  private static String suspendWhenReached(String otherwise) {
    return "suspended_at=case when status<>'SUSPENDED' and consecutive_failures+1>=? then cast(? as timestamptz) else suspended_at end,"
        + "status=case when status='SUSPENDED' or consecutive_failures+1>=? then 'SUSPENDED' else " + otherwise
        + " end";
  }

  private static String placeholders(int count) {
    return String.join(",", java.util.Collections.nCopies(count, "?"));
  }

  private static RowMapper<StoredKey> mapper() {
    return (rs, row) -> new StoredKey(rs.getObject("id", UUID.class), rs.getObject("organization_id", UUID.class),
        rs.getObject(STUDENT_ID, UUID.class), rs.getString("provider"), rs.getObject("credential_id", UUID.class),
        rs.getString("status"), rs.getString("last_failure_reason"), instant(rs, "last_failure_at"),
        rs.getString("consent_version"), instant(rs, "consent_accepted_at"), instant(rs, "created_at"),
        instant(rs, "rotated_at"), instant(rs, "last_used_at"), rs.getString("secret_mask"),
        rs.getInt("priority"), rs.getInt("consecutive_failures"), rs.getInt("secret_version"),
        instant(rs, "suspended_at"));
  }

  private static Instant instant(ResultSet rs, String column) throws SQLException {
    Timestamp value = rs.getTimestamp(column);
    return value == null ? null : value.toInstant();
  }

  private String write(Object value) {
    try {
      return json.writeValueAsString(value);
    } catch (JsonProcessingException failure) {
      throw new IllegalStateException("No se pudo serializar la configuración", failure);
    }
  }

  /** Columnas de la credencial según dónde está el secreto.
   * @param encrypted secretos cifrados, solo si es local
   * @param nonce nonce del cifrado, solo si es local
   * @param source {@code LOCAL} o {@code VAULT}
   * @param ref ruta en el Vault, solo si es del Vault
   * @param version versión en el Vault, solo si es del Vault */
  private record SecretColumns(byte[] encrypted, byte[] nonce, String source, String ref, Integer version) {
    static SecretColumns of(SecretHandle handle) {
      return switch (handle) {
        case LocalSecret local -> new SecretColumns(local.encryptedSecrets(), local.nonce(), "LOCAL", null, null);
        case VaultSecret vault -> new SecretColumns(null, null, "VAULT", vault.path(), vault.version());
      };
    }
  }
}

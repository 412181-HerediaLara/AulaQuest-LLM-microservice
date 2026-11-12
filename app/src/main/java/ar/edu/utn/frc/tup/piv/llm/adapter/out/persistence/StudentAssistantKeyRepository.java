package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort.LocalSecret;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort.SecretHandle;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort.VaultSecret;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** Keys propias de los alumnos: la fila de {@code student_assistant_key} y su
 * credencial con alcance STUDENT en {@code provider_credentials}. Nunca lee ni
 * escribe la key en claro. */
@Repository
public class StudentAssistantKeyRepository implements StudentAssistantKeyPort {
  /** Columnas de la key, con la máscara de su credencial. */
  private static final String SELECT =
      "select k.id,k.organization_id,k.student_id,k.provider,k.credential_id,k.status,k.last_failure_reason,"
          + "k.last_failure_at,k.consent_version,k.consent_accepted_at,k.created_at,k.rotated_at,k.last_used_at,"
          + "c.secret_mask from llm.student_assistant_key k join llm.provider_credentials c on c.id=k.credential_id";

  /** Razón por la que una key en enfriamiento vuelve a probarse. */
  private static final String QUOTA_REASON = "STUDENT_KEY_QUOTA";

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;

  /** Serializa la configuración pública. */
  private final ObjectMapper json;

  /** @param jdbcParam plantilla JDBC
   * @param jsonParam serializador JSON */
  public StudentAssistantKeyRepository(JdbcTemplate jdbcParam, ObjectMapper jsonParam) {
    this.jdbc = jdbcParam;
    this.json = jsonParam;
  }

  /** {@inheritDoc} */
  @Override
  public List<StoredKey> list(UUID organizationId, UUID studentId) {
    return jdbc.query(SELECT + " where k.organization_id=? and k.student_id=? order by k.created_at",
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
            + "consent_version,consent_accepted_at,created_at) values(?,?,?,?,?,'ACTIVE',?,?,?)",
        key.id(), key.organizationId(), key.studentId(), key.provider(), credential.id(), key.consentVersion(),
        Timestamp.from(key.now()), Timestamp.from(key.now()));
  }

  /** {@inheritDoc} */
  @Override
  public void markRotated(UUID keyId, String consentVersion, Instant now) {
    jdbc.update(
        "update llm.student_assistant_key set status='ACTIVE',last_failure_reason=null,last_failure_at=null,"
            + "consent_version=?,consent_accepted_at=?,rotated_at=? where id=?",
        consentVersion, Timestamp.from(now), Timestamp.from(now), keyId);
  }

  /** {@inheritDoc} */
  @Override
  @Transactional
  public boolean delete(UUID keyId) {
    List<UUID> credentials = jdbc.queryForList(
        "select credential_id from llm.student_assistant_key where id=?", UUID.class, keyId);
    jdbc.update("delete from llm.student_assistant_key where id=?", keyId);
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
        + " or (k.last_failure_reason=? and k.last_failure_at<=?))"
        + " order by (k.status='ACTIVE') desc,k.created_at limit 1";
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
    jdbc.update("update llm.student_assistant_key set last_failure_reason=?,last_failure_at=?"
        + " where credential_id=?", reason, Timestamp.from(at), credentialId);
  }

  /** {@inheritDoc} */
  @Override
  public void markFailing(UUID credentialId, String reason, Instant at) {
    jdbc.update("update llm.student_assistant_key set status='FAILING',last_failure_reason=?,last_failure_at=?"
        + " where credential_id=?", reason, Timestamp.from(at), credentialId);
  }

  /** {@inheritDoc} */
  @Override
  public void markActive(UUID credentialId) {
    jdbc.update("update llm.student_assistant_key set status='ACTIVE',last_failure_reason=null,"
        + "last_failure_at=null where credential_id=?", credentialId);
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
        (rs, row) -> new KeyStatus(rs.getObject("student_id", UUID.class), rs.getString("provider"),
            rs.getString("status")), args.toArray());
  }

  private static String placeholders(int count) {
    return String.join(",", java.util.Collections.nCopies(count, "?"));
  }

  private static RowMapper<StoredKey> mapper() {
    return (rs, row) -> new StoredKey(rs.getObject("id", UUID.class), rs.getObject("organization_id", UUID.class),
        rs.getObject("student_id", UUID.class), rs.getString("provider"), rs.getObject("credential_id", UUID.class),
        rs.getString("status"), rs.getString("last_failure_reason"), instant(rs, "last_failure_at"),
        rs.getString("consent_version"), instant(rs, "consent_accepted_at"), instant(rs, "created_at"),
        instant(rs, "rotated_at"), instant(rs, "last_used_at"), rs.getString("secret_mask"));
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

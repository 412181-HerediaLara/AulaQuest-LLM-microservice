package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort.LocalSecret;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort.SecretHandle;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort.VaultSecret;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Lee y escribe credenciales de proveedor (ADR-027): en la base queda solo la
 * referencia al secreto y la máscara, nunca la key en claro. */
public interface ProviderCredentialPort {
  /** Alcance de la key propia de un alumno. */
  String STUDENT_SCOPE = "STUDENT";

  /** @param input identidad reservada, alcance, configuración y secreto guardado
   * @param actor usuario que la crea
   * @return la credencial creada */
  Credential create(StoredCredential input, UUID actor);

  /**
   * @return organización del pedido en curso, que define la ruta de una key
   *     nueva en el Vault (M10); vacía si no hay una (alta personal, trabajo
   *     de fondo)
   */
  default Optional<UUID> organizationForNewSecret() {
    return Optional.empty();
  }

  /** @param id credencial a leer
   * @return la credencial, si existe */
  Optional<Credential> get(UUID id);

  /** Whether a key belongs to the organization of the current request: its own
   * organization or, when the column is empty, the owner of its course. Without
   * an organization in the request it answers the generic 404.
   * @param id key to check
   * @return {@code true} only if the key exists and belongs to that organization */
  boolean inRequestOrganization(UUID id);

  /** @param id credencial a deshabilitar */
  void disable(UUID id);

  /** @param id deployment a archivar */
  void archiveCandidate(UUID id);

  /** Identidad visible de una credencial: id, proveedor y nombre.
   * @param id id de la credencial
   * @param providerKey clave del proveedor
   * @param displayName nombre visible de la credencial
   * @param organizationId organización dueña, o {@code null} si es personal
   * @param scope {@code STUDENT} si es de un alumno; si no, se deduce */
  record CredentialIdentity(
      UUID id, String providerKey, String displayName, UUID organizationId, String scope) {
    /** Sin alcance explícito (todo lo que no es la key de un alumno).
     * @param idParam id de la credencial
     * @param providerKeyParam clave del proveedor
     * @param displayNameParam nombre visible
     * @param organizationIdParam organización, o {@code null} */
    public CredentialIdentity(UUID idParam, String providerKeyParam, String displayNameParam,
        UUID organizationIdParam) {
      this(idParam, providerKeyParam, displayNameParam, organizationIdParam, null);
    }

    /** Sin organización conocida (alta, fixtures y keys personales).
     * @param idParam id de la credencial
     * @param providerKeyParam clave del proveedor
     * @param displayNameParam nombre visible */
    public CredentialIdentity(UUID idParam, String providerKeyParam, String displayNameParam) {
      this(idParam, providerKeyParam, displayNameParam, null);
    }
  }

  /** @param encryptedSecrets secretos cifrados (solo legado local)
   * @param nonce nonce usado para cifrar los secretos (solo legado local)
   * @param mask máscara mostrable de los secretos
   * @param secretRef ruta en el Vault, o {@code null} si es local
   * @param secretVersion versión en el Vault, o {@code null} si es local */
  record CredentialSecrets(
      byte[] encryptedSecrets, byte[] nonce, String mask, String secretRef, Integer secretVersion) {
    /** Secretos cifrados localmente (legado).
     * @param encryptedParam secretos cifrados
     * @param nonceParam nonce usado para cifrar
     * @param maskParam máscara mostrable */
    public CredentialSecrets(byte[] encryptedParam, byte[] nonceParam, String maskParam) {
      this(encryptedParam, nonceParam, maskParam, null, null);
    }

    /** @return dónde leer los secretos: el Vault si hay ruta, si no el cifrado local */
    public SecretHandle handle() {
      return secretRef == null ? new LocalSecret(encryptedSecrets, nonce) : new VaultSecret(secretRef, secretVersion);
    }
  }

  /** @param configuration configuración pública (no sensible)
   * @param state estado de la credencial
   * @param createdAt fecha de creación
   * @param courseCohortId curso dueño, o {@code null} si es global
   * @param rotatedAt última rotación de la clave, o {@code null}
   * @param ownerUserId docente dueño ("Mis keys"), o {@code null} */
  record CredentialStatus(
      Map<String, String> configuration, String state, Instant createdAt, UUID courseCohortId, Instant rotatedAt,
      UUID ownerUserId) {
    /** Global o de un curso.
     * @param configurationParam configuración pública
     * @param stateParam estado de la credencial
     * @param createdAtParam fecha de creación
     * @param courseCohortIdParam curso dueño, o {@code null} si es global
     * @param rotatedAtParam última rotación de la clave, o {@code null} */
    public CredentialStatus(Map<String, String> configurationParam, String stateParam, Instant createdAtParam,
        UUID courseCohortIdParam, Instant rotatedAtParam) {
      this(configurationParam, stateParam, createdAtParam, courseCohortIdParam, rotatedAtParam, null);
    }

    /** Credencial global sin rotaciones.
     * @param configurationParam configuración pública
     * @param stateParam estado de la credencial
     * @param createdAtParam fecha de creación */
    public CredentialStatus(Map<String, String> configurationParam, String stateParam, Instant createdAtParam) {
      this(configurationParam, stateParam, createdAtParam, null, null, null);
    }
  }

  /** @param identity id reservado antes de escribir el secreto, protocolo y nombre
   * @param courseCohortId curso dueño, o {@code null} si es global
   * @param configuration configuración pública
   * @param secret referencia al secreto guardado
   * @param mask máscara mostrable
   * @param ownerUserId docente dueño ("Mis keys"), o {@code null} */
  record StoredCredential(
      CredentialIdentity identity, UUID courseCohortId, Map<String, String> configuration, SecretHandle secret,
      String mask, UUID ownerUserId) {
    /** Global o de un curso.
     * @param identityParam id, protocolo y nombre
     * @param courseCohortIdParam curso dueño, o {@code null} si es global
     * @param configurationParam configuración pública
     * @param secretParam referencia al secreto guardado
     * @param maskParam máscara mostrable */
    public StoredCredential(CredentialIdentity identityParam, UUID courseCohortIdParam,
        Map<String, String> configurationParam, SecretHandle secretParam, String maskParam) {
      this(identityParam, courseCohortIdParam, configurationParam, secretParam, maskParam, null);
    }

    /** @return id reservado de la credencial */
    public UUID id() {
      return identity.id();
    }

    /** @return nombre visible */
    public String name() {
      return identity.displayName();
    }
  }

  /** Credencial completa, con sus secretos ya cifrados.
   * @param identity id, proveedor y nombre visible
   * @param secrets secretos cifrados, nonce y máscara mostrable
   * @param status configuración pública, estado y fecha de creación */
  record Credential(CredentialIdentity identity, CredentialSecrets secrets, CredentialStatus status) {
    /** @return id de la credencial */
    public UUID id() {
      return identity.id();
    }

    /** @return clave del proveedor */
    public String providerKey() {
      return identity.providerKey();
    }

    /** @return nombre visible de la credencial */
    public String displayName() {
      return identity.displayName();
    }

    /** @return configuración pública (no sensible) */
    public Map<String, String> configuration() {
      return status.configuration();
    }

    /** @return secretos cifrados */
    public byte[] encryptedSecrets() {
      return secrets.encryptedSecrets();
    }

    /** @return nonce usado para cifrar los secretos */
    public byte[] nonce() {
      return secrets.nonce();
    }

    /** @return máscara mostrable de los secretos */
    public String mask() {
      return secrets.mask();
    }

    /** @return dónde leer los secretos de la credencial */
    public SecretHandle secretHandle() {
      return secrets.handle();
    }

    /** @return curso dueño, o {@code null} si es global */
    public UUID courseCohortId() {
      return status.courseCohortId();
    }

    /** @return docente dueño ("Mis keys"), o {@code null} */
    public UUID ownerUserId() {
      return status.ownerUserId();
    }

    /** @return organización dueña, o {@code null} si es personal */
    public UUID organizationId() {
      return identity.organizationId();
    }

    // Un solo lugar para el alcance: sin curso no siempre es global, una key
    // de un docente tampoco tiene curso. El registro físico del Gateway (PR
    // 190)
    // lo necesita para ai_call_log.credential_scope.
    /** @return {@code STUDENT}, {@code USER}, {@code COURSE} o {@code GLOBAL} */
    public String scopeName() {
      if (STUDENT_SCOPE.equals(identity.scope())) {
        return STUDENT_SCOPE;
      }
      if (status.ownerUserId() != null) {
        return "USER";
      }
      return status.courseCohortId() == null ? "GLOBAL" : "COURSE";
    }

    /** @return estado de la credencial */
    public String state() {
      return status.state();
    }

    /** @return fecha de creación */
    public Instant createdAt() {
      return status.createdAt();
    }
  }
}

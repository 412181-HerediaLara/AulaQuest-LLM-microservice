package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort.SecretHandle;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Keys propias de los alumnos para el asistente. En la base queda la
 * referencia a la credencial (el secreto vive en el Vault) y la máscara; la key
 * en claro no pasa por este puerto. Toda lectura y escritura lleva la
 * organización. */
public interface StudentAssistantKeyPort {
  /** Estado de una key que sirve. */
  String ACTIVE = "ACTIVE";
  /** Estado de una key que falló la última vez. */
  String FAILING = "FAILING";

  /** @param organizationId organización del alumno
   * @param studentId alumno
   * @return sus keys, de la más vieja a la más nueva */
  List<StoredKey> list(UUID organizationId, UUID studentId);

  /** @param organizationId organización del alumno
   * @param studentId alumno
   * @param provider nombre público del proveedor
   * @return la key, si la cargó */
  Optional<StoredKey> find(UUID organizationId, UUID studentId, String provider);

  /** Crea la credencial con alcance STUDENT y la fila de la key, juntas.
   * @param key datos de la key y de su credencial */
  void insert(NewKey key);

  /** Registra una rotación: key activa, sin falla, con el consentimiento nuevo.
   * @param keyId key rotada
   * @param consentVersion versión aceptada
   * @param now momento de la rotación */
  void markRotated(UUID keyId, String consentVersion, Instant now);

  /** Borra la fila de la key y su credencial.
   * @param keyId key a borrar
   * @return si existía */
  boolean delete(UUID keyId);

  /** La key que el asistente puede usar ahora (activa o con cuota repuesta).
   * @param organizationId organización del alumno
   * @param studentId alumno
   * @param providers proveedores aceptables (nombres públicos)
   * @param quotaRetryBefore fallas por cuota previas a esto se reintentan
   * @return la key utilizable, si hay una */
  Optional<UsableKey> findUsable(UUID organizationId, UUID studentId, Collection<String> providers,
      Instant quotaRetryBefore);

  /** @param organizationId organización del contexto de la llamada
   * @param studentId alumno dueño que se espera
   * @param credentialId credencial con alcance STUDENT
   * @return si esa credencial es la key de ese alumno en esa organización */
  boolean ownsCredential(UUID organizationId, UUID studentId, UUID credentialId);

  /** Anota la falla de una key sin cortarla: sigue activa y se vuelve a usar.
   * @param credentialId credencial de la key
   * @param reason razón estable ({@code STUDENT_KEY_*})
   * @param at momento de la falla */
  void recordFailure(UUID credentialId, String reason, Instant at);

  /** Marca una key como fallida con su razón.
   * @param credentialId credencial de la key
   * @param reason razón estable ({@code STUDENT_KEY_*})
   * @param at momento de la falla */
  void markFailing(UUID credentialId, String reason, Instant at);

  /** Marca una key como activa y borra su última falla.
   * @param credentialId credencial de la key */
  void markActive(UUID credentialId);

  /** @param credentialId credencial de la key
   * @param at momento del último uso */
  void touchLastUsed(UUID credentialId, Instant at);

  /** Estado de las keys de varios alumnos, para el docente.
   * @param organizationId organización consultada
   * @param studentIds alumnos
   * @return una fila por key encontrada */
  List<KeyStatus> statusesOf(UUID organizationId, Collection<UUID> studentIds);

  // Key guardada de un alumno: lleva la máscara, nunca la key.
  record StoredKey(UUID id, UUID organizationId, UUID studentId, String provider, UUID credentialId, String status,
      String lastFailureReason, Instant lastFailureAt, String consentVersion, Instant consentAcceptedAt,
      Instant createdAt, Instant rotatedAt, Instant lastUsedAt, String mask) { }

  // Credencial nueva del alumno, con su secreto ya guardado.
  record NewCredential(UUID id, String providerKey, String displayName, Map<String, String> configuration,
      SecretHandle secret, String mask) { }

  // Alta de una key: la organización sale del contexto del pedido.
  record NewKey(UUID id, UUID organizationId, UUID studentId, String provider, NewCredential credential,
      String consentVersion, Instant now) { }

  /** Key lista para usar: con esto se lee el secreto del Vault.
   * @param keyId id de la key
   * @param credentialId credencial con alcance STUDENT
   * @param provider nombre público del proveedor
   * @param providerKey protocolo instalado */
  record UsableKey(UUID keyId, UUID credentialId, String provider, String providerKey) { }

  /** @param studentId alumno
   * @param provider nombre público del proveedor
   * @param status {@code ACTIVE} o {@code FAILING} */
  record KeyStatus(UUID studentId, String provider, String status) { }
}

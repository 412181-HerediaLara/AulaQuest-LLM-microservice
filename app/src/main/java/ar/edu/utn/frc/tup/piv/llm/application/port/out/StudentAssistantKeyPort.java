package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort.SecretHandle;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.RetentionClass;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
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
  /** Estado de una key que acumuló demasiadas fallas seguidas: no entra en la
   * cadena hasta que se rota o una prueba sale bien. */
  String SUSPENDED = "SUSPENDED";
  /** Acción limitada: alta o rotación de una key. */
  String ACTION_SAVE = "SAVE";
  /** Acción limitada: prueba de conexión. */
  String ACTION_CONNECTION_TEST = "CONNECTION_TEST";

  /** @param organizationId organización del alumno
   * @param studentId alumno
   * @return sus keys, de la principal al respaldo */
  List<StoredKey> list(UUID organizationId, UUID studentId);

  /** @param organizationId organización del alumno
   * @param studentId alumno
   * @param provider nombre público del proveedor
   * @return la key, si la cargó */
  Optional<StoredKey> find(UUID organizationId, UUID studentId, String provider);

  /** Crea la credencial con alcance STUDENT y la fila de la key, juntas. La
   * key queda en la primera posición libre: la primera cargada es la
   * principal.
   * @param key datos de la key y de su credencial */
  void insert(NewKey key);

  /** Registra una rotación: key activa, sin fallas, con el consentimiento
   * nuevo y una versión más del secreto.
   * @param keyId key rotada
   * @param consentVersion versión aceptada
   * @param now momento de la rotación */
  void markRotated(UUID keyId, String consentVersion, Instant now);

  /** Borra la fila de la key y su credencial. Si era la principal, el respaldo
   * pasa a principal.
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
   * Suma a las fallas seguidas y, al llegar al máximo configurado, la deja
   * suspendida en la misma sentencia.
   * @param credentialId credencial de la key
   * @param reason razón estable ({@code STUDENT_KEY_*})
   * @param at momento de la falla */
  void recordFailure(UUID credentialId, String reason, Instant at);

  /** Marca una key como fallida con su razón. Suma a las fallas seguidas y, al
   * llegar al máximo configurado, la deja suspendida; una suspendida sigue
   * suspendida.
   * @param credentialId credencial de la key
   * @param reason razón estable ({@code STUDENT_KEY_*})
   * @param at momento de la falla */
  void markFailing(UUID credentialId, String reason, Instant at);

  /** Marca una key como activa, sin fallas ni suspensión.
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

  /** Cuántos de los alumnos tienen el proveedor como key principal y cuántos
   * como respaldo; solo cuentas, nunca quién.
   * @param organizationId organización consultada
   * @param studentIds alumnos del padrón autorizado
   * @param provider nombre público del proveedor
   * @return conteo de principales y respaldos */
  ProviderImpact providerImpact(UUID organizationId, Collection<UUID> studentIds, String provider);

  /** De los despliegues pedidos, los habilitados para BYOK y activos.
   * @param organizationId organización del curso
   * @param function {@code tutor} o {@code code_agent}
   * @param deploymentIds despliegues fijados por el curso para esa función
   * @return los que siguen habilitados */
  Set<UUID> enabledDeployments(UUID organizationId, String function, Collection<UUID> deploymentIds);

  /** Retención declarada por el ADMIN de los despliegues pedidos.
   * @param organizationId organización del curso
   * @param deploymentIds despliegues fijados por el curso para la función
   * @return su retención y aceptación; un despliegue sin marca no aparece */
  Map<UUID, ModelRetention> retentionOf(UUID organizationId, Collection<UUID> deploymentIds);

  // Cuenta una acción del alumno en la ventana si todavía no llegó al límite.
  /** @param organizationId organización del alumno
   * @param studentId alumno
   * @param action {@code SAVE} o {@code CONNECTION_TEST}
   * @param windowStart inicio de la hora de la ventana
   * @param limit máximo de acciones permitidas en la ventana
   * @return {@code true} si se contó; {@code false} si la ventana estaba llena */
  boolean consumeAction(UUID organizationId, UUID studentId, String action, Instant windowStart, int limit);

  /** Reordena las keys del alumno sin tocar las keys: la primera pasa a
   * principal y la segunda a respaldo.
   * @param organizationId organización del alumno
   * @param studentId alumno
   * @param providers proveedores de las keys, del principal al respaldo */
  void reorder(UUID organizationId, UUID studentId, List<String> providers);

  /** Retención de un modelo habilitado para BYOK.
   * @param retentionClass retención declarada por el ADMIN
   * @param acceptedForAssistedLevels si el ADMIN aceptó usarlo en ASISTIDO y AGENTE */
  record ModelRetention(RetentionClass retentionClass, boolean acceptedForAssistedLevels) {
    /** @return si el modelo puede atender ASISTIDO y AGENTE */
    public boolean assistedAllowed() {
      return retentionClass.allowsAssistedWithoutAcceptance() || acceptedForAssistedLevels;
    }
  }

  // Key guardada de un alumno: lleva la máscara, nunca la key.
  record StoredKey(UUID id, UUID organizationId, UUID studentId, String provider, UUID credentialId, String status,
      String lastFailureReason, Instant lastFailureAt, String consentVersion, Instant consentAcceptedAt,
      Instant createdAt, Instant rotatedAt, Instant lastUsedAt, String mask, int priority, int consecutiveFailures,
      int secretVersion, Instant suspendedAt) {
  }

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

  /** @param primary alumnos que lo tienen como key principal
   * @param backup alumnos que lo tienen como respaldo */
  record ProviderImpact(int primary, int backup) { }
}

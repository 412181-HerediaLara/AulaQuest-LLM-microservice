package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort.SecretHandle;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Operaciones administrativas de credenciales de proveedor (ADR-027):
 * unicidad, edición, rotación, modelos registrados y usos. */
public interface ProviderCredentialAdminPort {
  /** @param courseCohortId curso del alcance, o {@code null} si es global
   * @param name nombre visible a comprobar
   * @param excludeId credencial que se edita, o {@code null} en un alta
   * @return si el nombre ya está usado en el alcance */
  boolean nameTaken(UUID courseCohortId, String name, UUID excludeId);

  /** @param id credencial a editar
   * @param name nombre nuevo
   * @param configuration configuración nueva
   * @param actor usuario que edita */
  void updateDetails(UUID id, String name, Map<String, String> configuration, UUID actor);

  /** @param id credencial a rotar
   * @param secret secreto nuevo ya guardado
   * @param mask máscara nueva
   * @param actor usuario que rota */
  void rotate(UUID id, SecretHandle secret, String mask, UUID actor);

  /** @param credentialId credencial cuyos modelos se archivan */
  void archiveModelsOf(UUID credentialId);

  /** @param course curso del alcance, o {@code null} si es global
   * @return los ids de las credenciales activas del alcance */
  List<UUID> activeCredentialIds(UUID course);

  /** HU 10110: el nombre es único entre las keys de cada docente.
   * @param owner docente dueño
   * @param name nombre visible a comprobar
   * @param excludeId credencial que se edita, o {@code null} en un alta
   * @return si el docente ya tiene una key activa con ese nombre */
  boolean ownerNameTaken(UUID owner, String name, UUID excludeId);

  /** @param owner docente dueño
   * @return sus keys activas ("Mis keys") */
  List<UUID> ownedCredentialIds(UUID owner);

  /** @param credentialId credencial a consultar
   * @return qué funciones usan sus modelos */
  List<Usage> usages(UUID credentialId);

  /** @param deploymentId modelo consultado
   * @return los usos del deployment */
  List<String> deploymentUsages(UUID deploymentId);

  /** @param credentialId credencial a consultar
   * @return los modelos registrados del proveedor */
  List<Model> models(UUID credentialId);

  /** @param credentialId credencial a consultar
   * @return los modelos no archivados: los que ocupan lugar en el tope por proveedor */
  List<Model> liveModels(UUID credentialId);

  /** @param credentialId credencial del modelo
   * @param providerKey protocolo
   * @param modelId modelo del proveedor
   * @param kind {@code chat} o {@code embedding}
   * @return el modelo registrado */
  Model register(UUID credentialId, String providerKey, String modelId, String kind);

  /** @param deploymentId modelo consultado
   * @return la credencial dueña, aunque esté archivado, o {@code null} si no existe */
  UUID credentialOf(UUID deploymentId);

  /** Sets or clears the explicit request size limit of a deployment.
   * @param deploymentId deployment to change
   * @param maxRequestTokens new limit in tokens, or {@code null} for none
   * @return the state before the change, whose limit is {@code null} when the
   *     deployment had none, or empty when the deployment does not exist */
  Optional<PreviousRequestLimit> replaceMaxRequestTokens(UUID deploymentId, Integer maxRequestTokens);

  /** @param function función
   * @param role {@code principal}, {@code respaldo N} o {@code candidato}
   * @param deploymentId modelo registrado
   * @param modelId modelo del proveedor
   * @param courseCohortId curso que lo usa, o {@code null} si es global */
  record Usage(String function, String role, UUID deploymentId, String modelId, UUID courseCohortId) { }

  /** @param id modelo registrado
   * @param modelId modelo del proveedor
   * @param kind {@code chat} o {@code embedding}
   * @param limitsSource PROVIDER, MANUAL or null */
  record Model(UUID id, String modelId, String kind, String limitsSource) {
    /** Model without certified limits.
     * @param idParam registered model
     * @param modelIdParam provider model
     * @param kindParam {@code chat} or {@code embedding} */
    public Model(UUID idParam, String modelIdParam, String kindParam) {
      this(idParam, modelIdParam, kindParam, null);
    }
  }

  /** Request limit a deployment had before it was replaced.
   * @param tokens previous limit in tokens, or {@code null} when it had none */
  record PreviousRequestLimit(Integer tokens) { }
}

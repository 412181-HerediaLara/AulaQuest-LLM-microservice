package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Modelos del sistema que el ADMIN habilita para la key del alumno. */
public interface ByokModelPort {
  /** @param organizationId organización del ADMIN
   * @param admittedProviders proveedores del catálogo
   * @return los modelos de chat del sistema de esos proveedores, con sus marcas */
  List<ByokModel> list(UUID organizationId, List<String> admittedProviders);

  /** Reemplaza las marcas de la organización en una transacción.
   * @param organizationId organización del ADMIN
   * @param marks marcas a dejar; los modelos que no vienen quedan sin marca
   * @param actor ADMIN que las cambia
   * @param at instante del cambio */
  void replace(UUID organizationId, List<Mark> marks, UUID actor, Instant at);

  /** @param organizationId organización del ADMIN
   * @param deploymentIds despliegues a comprobar
   * @param admittedProviders proveedores del catálogo
   * @return los que existen en la organización y son de un proveedor del catálogo */
  Set<UUID> existing(UUID organizationId, Set<UUID> deploymentIds, List<String> admittedProviders);

  /** Da de alta un modelo de Codex en el catálogo de la organización. La fila no
   * lleva credencial del sistema: la llamada siempre usa la del alumno.
   * @param organizationId organización del ADMIN
   * @param modelId modelo del proveedor
   * @return el modelo creado */
  ByokModel addCatalogModel(UUID organizationId, String modelId);

  /** @param organizationId organización del ADMIN
   * @param deploymentId despliegue del catálogo
   * @return el modelo de Codex de la organización, si existe y está habilitado */
  Optional<ByokModel> catalogModel(UUID organizationId, UUID deploymentId);

  /** @param organizationId organización del ADMIN
   * @param modelId modelo del proveedor
   * @return si ya hay un modelo de Codex habilitado con ese identificador */
  boolean catalogModelExists(UUID organizationId, String modelId);

  /** Da de baja un modelo de Codex. Si alguna referencia lo impide, lo deja
   * deshabilitado en vez de borrarlo.
   * @param organizationId organización del ADMIN
   * @param deploymentId despliegue del catálogo
   * @return si existía y quedó fuera del catálogo */
  boolean removeCatalogModel(UUID organizationId, UUID deploymentId);

  /** @param deploymentId despliegue del sistema
   * @param provider proveedor del catálogo
   * @param modelId modelo del proveedor
   * @param displayName nombre para mostrar
   * @param tutorEnabled habilitado para el tutor
   * @param codeAgentEnabled habilitado para Ask y Agent */
  record ByokModel(UUID deploymentId, String provider, String modelId, String displayName, boolean tutorEnabled,
      boolean codeAgentEnabled) { }

  /** @param deploymentId despliegue
   * @param tutorEnabled marca del tutor
   * @param codeAgentEnabled marca de Ask y Agent */
  record Mark(UUID deploymentId, boolean tutorEnabled, boolean codeAgentEnabled) { }
}

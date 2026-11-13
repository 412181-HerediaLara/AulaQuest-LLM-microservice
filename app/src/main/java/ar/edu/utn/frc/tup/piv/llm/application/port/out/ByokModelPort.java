package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Modelos del sistema que el ADMIN habilita para la key propia del alumno, por función. */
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

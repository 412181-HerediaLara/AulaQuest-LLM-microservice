package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.List;
import java.util.UUID;

/** Persiste respaldos y bloquea los recursos administrativos de una asignación. */
public interface ModelAssignmentCandidatePort {
  /** @param function función cuya escritura se serializa. */
  void lock(ModelFunction function);

  /** @param ids deployments a bloquear en orden UUID.
   * @return estado administrativo de los deployments bloqueados. */
  List<AdminDeployment> lockDeployments(List<UUID> ids);

  /** @param function función cuyos respaldos se eliminan. */
  void deleteBackups(ModelFunction function);

  /** @param function función dueña del respaldo.
   * @param priority prioridad persistida.
   * @param deploymentId deployment de respaldo. */
  void insertBackup(ModelFunction function, int priority, UUID deploymentId);

  // credentialOwnerId: docente dueño de una key personal, que nunca se asigna
  // globalmente (decisión del 2026-10-21). kind: chat, embedding o moderation.
  record AdminDeployment(UUID id, String deploymentState, UUID credentialId, String providerKey,
                         String credentialState, String credentialProviderKey, UUID credentialCourseId,
                         UUID credentialOwnerId, String kind) { }
}

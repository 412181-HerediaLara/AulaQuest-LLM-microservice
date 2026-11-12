package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Política de cada curso para la key del alumno y los modelos del sistema que
 * fija por proveedor. Toda lectura y escritura lleva la organización. */
public interface CourseStudentKeyPolicyPort {
  /** @param organizationId organización del curso
   * @param courseId curso (cohorte)
   * @return la política con sus modelos, si el curso la configuró */
  Optional<Policy> find(UUID organizationId, UUID courseId);

  /** Crea o reemplaza la política y sus modelos, en una transacción.
   * @param policy política a guardar */
  void save(Policy policy);

  /** @param organizationId organización del curso
   * @param courseId curso (cohorte)
   * @return si había una política */
  boolean delete(UUID organizationId, UUID courseId);

  /** Modelos de chat del sistema que el curso puede fijar: despliegues activos
   * de keys globales de la organización o de keys del curso.
   * @param organizationId organización del curso
   * @param courseId curso (cohorte)
   * @param admittedProviders proveedores admitidos para el alumno
   * @return los modelos, ordenados por proveedor y modelo */
  List<AvailableModel> availableModels(UUID organizationId, UUID courseId, List<String> admittedProviders);

  // Política de un curso con sus modelos fijados, en orden.
  record Policy(UUID organizationId, UUID courseId, String practiceMode, String assessmentMode,
      List<PinnedModel> models, UUID updatedBy, Instant updatedAt) {
    /** Copia defensiva de los modelos. */
    public Policy {
      models = List.copyOf(models);
    }
  }

  /** @param provider nombre público del proveedor
   * @param deploymentId despliegue del sistema
   * @param modelId modelo del proveedor */
  record PinnedModel(String provider, UUID deploymentId, String modelId) { }

  /** @param provider nombre público del proveedor
   * @param deploymentId despliegue del sistema
   * @param modelId modelo del proveedor
   * @param displayName nombre para mostrar */
  record AvailableModel(String provider, UUID deploymentId, String modelId, String displayName) { }
}

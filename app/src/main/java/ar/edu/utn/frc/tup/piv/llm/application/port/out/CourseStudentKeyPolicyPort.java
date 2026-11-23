package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.studentkey.RetentionClass;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Política de cada curso para la key del alumno y los modelos del sistema que
 * fija por proveedor. Toda lectura y escritura lleva la organización. */
public interface CourseStudentKeyPolicyPort {
  /** Función de la ayuda de código, la que ya usaba BYOK. */
  String CODE_AGENT = "code_agent";
  /** Función del tutor socrático. */
  String TUTOR = "tutor";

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

  /** Quita de la política del curso los modelos fijados que son de estos despliegues.
   * @param organizationId organización del curso
   * @param courseId curso (cohorte)
   * @param deploymentIds despliegues que el curso quitó de su catálogo */
  void unpin(UUID organizationId, UUID courseId, Collection<UUID> deploymentIds);

  /** Toma el lock del catálogo BYOK de la organización hasta el fin de la
   * transacción: el mismo que las altas y la promoción de modelos.
   * @param organizationId organización del curso */
  void lockCatalog(UUID organizationId);

  /** Modelos de chat del sistema que el curso puede fijar: despliegues activos
   * de keys globales de la organización o de keys del curso.
   * @param organizationId organización del curso
   * @param courseId curso (cohorte)
   * @param admittedProviders proveedores admitidos para el alumno
   * @return los modelos, ordenados por proveedor y modelo */
  List<AvailableModel> availableModels(UUID organizationId, UUID courseId, List<String> admittedProviders);

  /** Modelos de chat del sistema que el ADMIN habilitó para BYOK y que el
   * curso puede fijar, una entrada por (modelo, función).
   * @param organizationId organización del curso
   * @param courseId curso (cohorte)
   * @param admittedProviders proveedores admitidos para el alumno
   * @return los modelos, ordenados por proveedor, modelo y función */
  List<FunctionModel> availableByFunction(UUID organizationId, UUID courseId, List<String> admittedProviders);

  // Política de un curso. models() son solo los de code_agent; pins() trae
  // todos los fijados.
  record Policy(UUID organizationId, UUID courseId, String practiceMode, String assessmentMode,
      List<PinnedModel> models, UUID updatedBy, Instant updatedAt, List<FunctionPin> pins) {
    /** Copia defensiva de los modelos. */
    public Policy {
      models = List.copyOf(models);
      pins = List.copyOf(pins);
    }

    // Policy that only pins code_agent models.
    Policy(UUID organizationIdParam, UUID courseIdParam, String practiceModeParam,
        String assessmentModeParam, List<PinnedModel> modelsParam, UUID updatedByParam, Instant updatedAtParam) {
      this(organizationIdParam, courseIdParam, practiceModeParam, assessmentModeParam, modelsParam, updatedByParam,
          updatedAtParam, modelsParam.stream().map(model -> new FunctionPin(model.provider(), CODE_AGENT,
              model.deploymentId(), model.modelId())).toList());
    }
  }

  /** @param provider nombre público del proveedor
   * @param function {@code tutor} o {@code code_agent}
   * @param deploymentId despliegue del sistema
   * @param modelId modelo del proveedor */
  record FunctionPin(String provider, String function, UUID deploymentId, String modelId) { }

  // Un modelo que el ADMIN habilitó para una función.
  // - provider: nombre público del proveedor
  // - function: tutor o code_agent
  // - deploymentId: despliegue del sistema
  // - modelId: modelo del proveedor
  // - displayName: nombre para mostrar
  // - providerLabel: nombre del proveedor para mostrar
  // - retentionClass: retención declarada por el ADMIN
  // - acceptedForAssistedLevels: el ADMIN lo aceptó para ASISTIDO y AGENTE
  record FunctionModel(String provider, String function, UUID deploymentId, String modelId, String displayName,
      String providerLabel, RetentionClass retentionClass, boolean acceptedForAssistedLevels) {
    /** @return si atiende ASISTIDO y AGENTE: retención conocida o aceptado */
    public boolean assistedAllowed() {
      return retentionClass.allowsAssistedWithoutAcceptance() || acceptedForAssistedLevels;
    }
  }

  /** @param provider nombre público del proveedor
   * @param deploymentId despliegue del sistema
   * @param modelId modelo del proveedor */
  record PinnedModel(String provider, UUID deploymentId, String modelId) { }

  /** @param provider nombre público del proveedor
   * @param deploymentId despliegue del sistema
   * @param modelId modelo del proveedor
   * @param displayName nombre para mostrar
   * @param providerLabel nombre del proveedor para mostrar */
  record AvailableModel(String provider, UUID deploymentId, String modelId, String displayName,
      String providerLabel) { }
}

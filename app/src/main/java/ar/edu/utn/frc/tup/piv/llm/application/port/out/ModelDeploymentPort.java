package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import java.util.Optional;
import java.util.List;
import java.util.UUID;

/** Resolves model deployments required by application use cases. */
public interface ModelDeploymentPort {
  /** Looks up a deployment by its persistent identifier.
   * @param deploymentId identifier to resolve
   * @return deployment summary when it exists */
  Optional<ModelDeploymentSummary> byId(UUID deploymentId);

  /** Lists deployments enabled for model invocation.
   * @return enabled deployment summaries */
  List<ModelDeploymentSummary> listEnabledDeployments();

  /** ADR-027: modelos globales habilitados más los de las keys del curso.
   * @param courseCohortId curso de la llamada, o {@code null}
   * @return despliegues habilitados para ese curso */
  default List<ModelDeploymentSummary> listEnabledForCourse(UUID courseCohortId) {
    return listEnabledDeployments();
  }

  /** HU 10086 y tarea 10139: la key de un modelo registrado, para el fusible por
   * key y para registrar qué key pagó cada llamada. Un modelo nunca cambia de
   * key.
   * @param deploymentId modelo registrado
   * @return la key del modelo, o vacío si no existe */
  default Optional<UUID> credentialOf(UUID deploymentId) {
    return Optional.empty();
  }

  /** Modelos que se pueden elegir en un curso: los globales habilitados por el
   * admin, los de las keys del curso y los de las keys propias de quien mira
   * (HU 10110 y 10112).
   * @param courseCohortId curso
   * @param viewer usuario que elige; sus keys propias suman sus modelos
   * @return las opciones, con el tipo del modelo y la key de la que salen */
  default List<CourseModelOption> courseOptions(UUID courseCohortId, UUID viewer) {
    return listEnabledForCourse(courseCohortId).stream()
        .map(d -> new CourseModelOption(d, "chat", null, null, "GLOBAL", false)).toList();
  }

  /** @param deployment modelo habilitado
   * @param kind {@code chat} o {@code embedding}
   * @param credentialId key de la que sale
   * @param credentialName nombre visible de la key
   * @param credentialScope {@code GLOBAL}, {@code COURSE} o {@code USER}
   * @param mine si la key es de quien mira */
  record CourseModelOption(ModelDeploymentSummary deployment, String kind, UUID credentialId,
      String credentialName, String credentialScope, boolean mine) { }
}

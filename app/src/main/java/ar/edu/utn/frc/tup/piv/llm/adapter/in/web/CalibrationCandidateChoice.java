package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Modelo que el llamador eligió para lanzar una calibración: tiene que ser
 * un candidato vigente, el mismo criterio que la confirmación de una rúbrica.
 * Elegirlo no cambia el destino global ni el evaluador del curso. */
final class CalibrationCandidateChoice {

  private CalibrationCandidateChoice() { }

  /** @param deployments candidatos de calibración
   * @param deploymentId modelo elegido; null si no se eligió
   * @return el modelo elegido, o vacío para usar el que rige por defecto */
  static Optional<UUID> of(ProviderCredentialRepository deployments, UUID deploymentId) {
    if (deploymentId == null) {
      return Optional.empty();
    }
    boolean known = deployments.deployments().stream().anyMatch(d -> deploymentId.equals(d.id()));
    if (!known) {
      throw CatalogCodes.unprocessable("El modelo elegido no es un candidato de calibración",
          "deployment_id", CatalogCodes.VALIDATION_INVALID_VALUE, Map.of());
    }
    return Optional.of(deploymentId);
  }

  /** Una clave repetida devuelve la corrida que ya dejó; con otro modelo
   * elegido es otro pedido, como en las confirmaciones.
   * @param chosen modelo elegido; null no exige nada
   * @param runModel modelo de la corrida devuelta */
  static void requireSameModel(UUID chosen, UUID runModel) {
    if (chosen != null && !chosen.equals(runModel)) {
      throw new CodedException(CatalogCodes.LLM_IDEMPOTENCY_KEY_REUSED,
          "La clave ya se usó para una corrida con otro modelo");
    }
  }
}

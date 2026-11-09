package ar.edu.utn.frc.tup.piv.llm.application.calibration;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/** Modelo que el llamador eligió para lanzar una calibración: tiene que ser
 * un candidato vigente, el mismo criterio que la confirmación de una rúbrica.
 * Elegirlo no cambia el destino global ni el evaluador del curso. */
public final class CalibrationCandidateChoice {

  private CalibrationCandidateChoice() { }

  /** @param candidates ids de los candidatos vigentes; se leen solo si se eligió uno
   * @param deploymentId modelo elegido; null si no se eligió
   * @return el modelo elegido, o vacío para usar el que rige por defecto
   * @throws CodedException 422 si el elegido no es un candidato */
  public static Optional<UUID> of(Supplier<? extends Collection<UUID>> candidates, UUID deploymentId) {
    if (deploymentId == null) {
      return Optional.empty();
    }
    if (!candidates.get().contains(deploymentId)) {
      throw CatalogCodes.unprocessable("El modelo elegido no es un candidato de calibración",
          "deployment_id", CatalogCodes.VALIDATION_INVALID_VALUE, Map.of());
    }
    return Optional.of(deploymentId);
  }

  /** Una clave repetida devuelve la corrida que ya dejó; con otro modelo
   * elegido es otro pedido, como en las confirmaciones.
   * @param chosen modelo elegido; null no exige nada
   * @param runModel modelo de la corrida devuelta */
  public static void requireSameModel(UUID chosen, UUID runModel) {
    if (chosen != null && !chosen.equals(runModel)) {
      throw new CodedException(CatalogCodes.LLM_IDEMPOTENCY_KEY_REUSED,
          "La clave ya se usó para una corrida con otro modelo");
    }
  }
}

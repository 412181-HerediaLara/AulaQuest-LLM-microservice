package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RubricConfirmationLookupPort;
import java.util.UUID;

/** Reglas al repetir una confirmación con la misma clave de idempotencia. */
final class ConfirmationReplay {
  private ConfirmationReplay() {
  }

  /** Repetir la clave con otro modelo es otro pedido: no se devuelve la corrida del primero.
   * @param confirmations corridas que dejaron las confirmaciones
   * @param runId corrida que ya dejó la clave
   * @param deploymentId modelo del pedido repetido, o {@code null} si no eligió uno */
  static void requireSameModel(RubricConfirmationLookupPort confirmations, UUID runId, UUID deploymentId) {
    if (deploymentId != null && !deploymentId.equals(confirmations.deploymentOf(runId).orElse(null))) {
      throw new CodedException(CatalogCodes.LLM_IDEMPOTENCY_KEY_REUSED,
          "La clave ya se usó para una corrida con otro modelo");
    }
  }
}

package ar.edu.utn.frc.tup.piv.llm.application.port.in;

import java.util.UUID;

/**
 * Suspende una calibración vigente cuando la verificación detecta que cambió
 * la identidad del modelo que la certificó.
 */
public interface ModelIdentitySuspensionUseCase {

  /**
   * Deja la corrida como expirada por {@code MODEL_IDENTITY_CHANGED} y
   * publica {@code CALIBRATION_SUSPENDED}. No hace nada si la corrida ya no
   * está vigente, de modo que repetirlo no duplica el hecho.
   * @param runId corrida de calibración cuya identidad de modelo cambió
   * @return {@code true} si la suspendió ahora, {@code false} si ya no estaba
   *   vigente
   */
  boolean suspendForModelChange(UUID runId);
}

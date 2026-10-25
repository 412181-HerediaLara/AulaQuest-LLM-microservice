package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import java.util.UUID;

/** "Probar" una key personal: una inferencia real y mínima que, si responde,
 * reabre la suspensión (ADR-029). La frontera física y la redacción de errores
 * quedan en el adaptador. */
public interface PersonalKeyProbePort {
  /** @param credentialId key personal a probar
   * @param modelId modelo con el que se la prueba
   * @param actor docente que dispara la prueba, para la auditoría */
  void probe(UUID credentialId, String modelId, CallerIdentity actor);
}

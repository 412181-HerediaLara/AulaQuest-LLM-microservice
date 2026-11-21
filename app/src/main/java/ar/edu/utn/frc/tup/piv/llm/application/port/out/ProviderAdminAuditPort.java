package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.model.ProviderAdminFact;

/** Bitácora de las operaciones administrativas sobre credenciales de proveedor. */
public interface ProviderAdminAuditPort {
  /** Guarda el hecho en la transacción de quien llama.
   * @param fact hecho confirmado, sin datos sensibles */
  void append(ProviderAdminFact fact);
}

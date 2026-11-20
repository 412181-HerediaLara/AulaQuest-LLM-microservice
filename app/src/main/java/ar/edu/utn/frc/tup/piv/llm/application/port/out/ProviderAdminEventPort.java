package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.model.ProviderAdminFact;

/** Aviso del hecho al historial de Backoffice (contrato propuesto, issue 511). */
public interface ProviderAdminEventPort {
  /** Encola el evento en la transacción de quien llama.
   * @param fact hecho confirmado y publicable
   * @return {@code true} si se encoló; {@code false} si ya estaba o está apagado */
  boolean publish(ProviderAdminFact fact);
}

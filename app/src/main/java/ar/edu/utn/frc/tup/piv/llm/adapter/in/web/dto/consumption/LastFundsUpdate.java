package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption;

import ar.edu.utn.frc.tup.piv.llm.application.model.ProviderFundsEntry;
import java.time.Instant;
import java.util.UUID;

/** Ultima carga de fondos de un proveedor.
 * @param by administrador que la hizo, solo su identificador
 * @param at instante de la carga, en UTC */
public record LastFundsUpdate(UUID by, Instant at) {

  /** @param entry carga de fondos
   * @return la ultima carga, o {@code null} si el proveedor nunca tuvo */
  public static LastFundsUpdate from(ProviderFundsEntry entry) {
    return entry == null ? null : new LastFundsUpdate(entry.createdBy(), entry.createdAt());
  }
}

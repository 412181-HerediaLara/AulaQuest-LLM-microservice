package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.model.AiModelPrice;
import java.time.Instant;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.PriceSnapshot;
import java.util.Optional;

/** Precios por modelo, configurables sin tocar el codigo. */
public interface AiModelPricePort {

  /** @param provider proveedor, en minusculas
   * @param model modelo
   * @param at instante al que debe regir el precio
   * @return el precio vigente, o vacio si el modelo no tiene precio */
  Optional<AiModelPrice> findEffective(
      String provider, String model, Instant at);
  /** Snapshot auditable, independiente del cálculo legacy.
   * @param provider proveedor
   * @param model modelo
   * @param at instante de despacho
   * @return snapshot con origen; vacío si la implementación no lo conoce */
  default Optional<PriceSnapshot> findSnapshot(String provider, String model, Instant at) {
    return Optional.empty();
  }
}

package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.model.ProviderFundsEntry;
import java.util.Map;
import java.util.Optional;

/** Fondos declarados por proveedor. Solo se agregan filas, nunca se editan. */
public interface AiProviderFundsPort {

  /** @param entry carga de fondos a agregar */
  void append(ProviderFundsEntry entry);

  /** @return la carga mas reciente de cada proveedor, por clave */
  Map<String, ProviderFundsEntry> latestByProvider();

  /** @param providerKey proveedor, en minusculas
   * @return su carga mas reciente, o vacio si nunca se declaro */
  Optional<ProviderFundsEntry> latest(String providerKey);
}

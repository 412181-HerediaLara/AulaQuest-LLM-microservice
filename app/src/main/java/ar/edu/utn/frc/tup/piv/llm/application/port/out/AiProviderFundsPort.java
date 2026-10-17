package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.model.ProviderFundsEntry;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Fondos declarados por proveedor. Solo se agregan filas, nunca se editan. */
public interface AiProviderFundsPort {

  /** @param entry carga de fondos a agregar */
  void append(ProviderFundsEntry entry);

  /** @return la carga mas reciente de cada proveedor, por clave */
  Map<String, ProviderFundsEntry> latestByProvider();

  /** @param providerKey proveedor, en minusculas
   * @return su carga mas reciente, o vacio si nunca se declaro */
  Optional<ProviderFundsEntry> latest(String providerKey);

  /** Tarea 10131: con varias keys del mismo proveedor, los fondos van por key.
   * @param entry carga de fondos a agregar
   * @param credentialId key global a la que corresponde */
  void appendForCredential(ProviderFundsEntry entry, UUID credentialId);

  /** @return la carga mas reciente de cada key global, por id de key */
  Map<UUID, ProviderFundsEntry> latestByCredential();

  /** @return las keys globales activas (las que paga la plataforma), de la más
   * vieja a la más nueva */
  List<GlobalKey> globalKeys();

  /** @param id key
   * @param providerKey protocolo
   * @param displayName nombre visible */
  record GlobalKey(UUID id, String providerKey, String displayName) { }
}

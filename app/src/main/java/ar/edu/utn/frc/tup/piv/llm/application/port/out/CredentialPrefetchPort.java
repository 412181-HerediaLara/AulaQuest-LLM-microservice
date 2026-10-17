package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.util.UUID;

/** HU 10088: deja la key de una credencial en la caché antes de que corra el
 * plazo de una llamada. En producción la primera consulta al tutor después de
 * cargar la key se quedaba sin tiempo: en los 2,5 s entraban el clasificador,
 * la lectura del Vault y la primera conexión. */
public interface CredentialPrefetchPort {
  /** Lee la key y la guarda en la caché; si falla no lanza: la llamada real
   * informa el error.
   * @param credentialId credencial cuya key se precarga */
  void prefetch(UUID credentialId);
}

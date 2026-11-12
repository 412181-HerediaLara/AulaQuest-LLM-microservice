package ar.edu.utn.frc.tup.piv.llm.application.studentkey;

import java.util.Map;
import java.util.List;

/** Proveedor que un alumno puede usar con su propia key.
 * @param id nombre público del proveedor ({@code openai}, {@code gemini})
 * @param label nombre para mostrar
 * @param providerKey protocolo instalado que lo atiende
 * @param configuration configuración fija del servidor; el alumno nunca la elige */
public record StudentKeyProvider(String id, String label, String providerKey, Map<String, String> configuration,
    String keyPrefix, int minKeyLength, int maxKeyLength, List<String> allowedHosts) {
  /** Campo del secreto que guarda la API key en todos los protocolos admitidos. */
  public static final String SECRET_FIELD = "apiKey";

  /** Copia defensiva de la configuración. */
  public StudentKeyProvider {
    configuration = Map.copyOf(configuration);
    allowedHosts = List.copyOf(allowedHosts);
  }

  /** @param apiKey key del alumno
   * @return los secretos que el almacén de claves guarda */
  public Map<String, String> secrets(String apiKey) {
    return Map.of(SECRET_FIELD, apiKey.trim());
  }
}

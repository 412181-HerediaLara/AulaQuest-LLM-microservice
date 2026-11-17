package ar.edu.utn.frc.tup.piv.llm.application.studentkey;

import java.util.List;
import java.util.Map;

// Proveedor que un alumno puede usar con su propia key. Sale de los modelos
// que el ADMIN habilitó, nunca de lo que mande el alumno.
// - id: identificador público y estable ({@code openai}, {@code gemini},
//   {@code anthropic}, o el host del servicio compatible; véase
//   {@link ByokProviderId})
// - label: nombre para mostrar
// - providerKey: protocolo instalado que lo atiende
// - configuration: configuración fija del servidor (la baseUrl del despliegue
//   del ADMIN); el alumno nunca la elige
// - keyPrefix: prefijo que debe tener la key; vacío si el formato del
//   proveedor no se valida
// - minKeyLength: largo mínimo de la key
// - maxKeyLength: largo máximo de la key
// - allowedHosts: hosts a los que puede apuntar el proveedor
// - retention: la clase de retención menos favorable de sus modelos
// - probeMode: cómo se prueba la key ({@code MODELS} o {@code CHAT_1_TOKEN})
// - probeModel: modelo de la prueba por chat, o {@code null}
public record StudentKeyProvider(String id, String label, String providerKey, Map<String, String> configuration,
    String keyPrefix, int minKeyLength, int maxKeyLength, List<String> allowedHosts, RetentionClass retention,
    String probeMode, String probeModel) {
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

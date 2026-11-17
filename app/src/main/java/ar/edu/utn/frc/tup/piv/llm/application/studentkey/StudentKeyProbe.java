package ar.edu.utn.frc.tup.piv.llm.application.studentkey;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokModelPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentEndpointCheckPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.ProviderCredentialAdminService;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Prueba y formato de la key de un alumno según su proveedor. */
final class StudentKeyProbe {
  /** Campo del cuerpo con la key. */
  private static final String API_KEY_FIELD = "api_key";

  /** Prueba de conexión con el proveedor, la misma de "Mis keys". */
  private final ProviderCredentialAdminService connection;

  /** Política del destino de la key. */
  private final StudentEndpointCheckPort endpoints;

  /** @param endpointsParam destination policy
   * @param connectionParam prueba de conexión con el proveedor */
  StudentKeyProbe(ProviderCredentialAdminService connectionParam, StudentEndpointCheckPort endpointsParam) {
    this.connection = connectionParam;
    this.endpoints = endpointsParam;
  }

  /** GET /models cuando el proveedor lo publica; para los hosts sin /models,
   * una inferencia de un token con el modelo que el ADMIN marcó.
   * @param provider proveedor de la key
   * @param apiKey key a probar
   * @return latencia del proveedor en milisegundos
   * @throws StudentKeyException 424 si el proveedor no la acepta */
  long run(StudentKeyProvider provider, String apiKey) {
    try {
      endpoints.requireStudentEndpoint(provider.providerKey(), provider.configuration());
      boolean chat = ByokModelPort.PROBE_CHAT_1_TOKEN.equals(provider.probeMode()) && provider.probeModel() != null;
      var result = chat
          ? connection.testChat(provider.providerKey(), provider.configuration(), provider.secrets(apiKey),
              provider.probeModel())
          : connection.testConnection(provider.providerKey(), provider.configuration(), provider.secrets(apiKey));
      return result.latencyMs();
    } catch (ProviderException failure) {
      throw StudentKeyException.rejected(StudentKeyFailure.of(failure));
    }
  }

  /** El largo y el prefijo (solo de los proveedores de formato conocido) se
   * validan antes de llamar al proveedor; el mensaje no repite la key.
   * @param provider proveedor cuyas reglas de formato se aplican
   * @param apiKey key a validar */
  static void requireFormat(StudentKeyProvider provider, String apiKey) {
    List<Map<String, Object>> errors = new ArrayList<>();
    if (!provider.keyPrefix().isEmpty() && !apiKey.startsWith(provider.keyPrefix())) {
      errors.add(CatalogCodes.fieldError(API_KEY_FIELD, StudentAssistantKeyService.KEY_FORMAT,
          Map.of("prefix", provider.keyPrefix())));
    }
    boolean spaces = apiKey.chars().anyMatch(Character::isWhitespace);
    if (spaces || apiKey.length() < provider.minKeyLength() || apiKey.length() > provider.maxKeyLength()) {
      errors.add(CatalogCodes.fieldError(API_KEY_FIELD, StudentAssistantKeyService.KEY_LENGTH,
          Map.of("min", provider.minKeyLength(), "max", provider.maxKeyLength())));
    }
    if (!errors.isEmpty()) {
      throw CatalogCodes.unprocessable("La key no tiene el formato que usa el proveedor.", errors);
    }
  }
}

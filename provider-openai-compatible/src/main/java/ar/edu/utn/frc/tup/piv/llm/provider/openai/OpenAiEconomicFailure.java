package ar.edu.utn.frc.tup.piv.llm.provider.openai;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Set;

/** Extrae únicamente códigos permitidos; nunca conserva cuerpos ni mensajes. */
final class OpenAiEconomicFailure {
  /** Límite local para inspeccionar un error, no para registrar su contenido. */
  private static final int MAX_ERROR_LENGTH = 16_384;
  /** HTTP pago requerido. */
  private static final int PAYMENT_REQUIRED = 402;
  /** HTTP límite de capacidad, que por sí solo no demuestra falta de fondos. */
  private static final int CAPACITY_LIMITED = 429;
  /** Códigos inequívocos; un 429 o texto libre no alcanza. */
  private static final Set<String> ECONOMIC_CODES = Set.of("insufficient_quota", "billing_hard_limit_reached");

  private OpenAiEconomicFailure() { }

  /** @param status status HTTP
   * @param body cuerpo efímero, nunca retenido
   * @param mapper JSON
   * @return metadata segura */
  static ProviderFailure from(int status, String body, ObjectMapper mapper) {
    if ((status != CAPACITY_LIMITED && status != PAYMENT_REQUIRED) || body == null || body.length() > MAX_ERROR_LENGTH) {
      return ProviderFailure.http(status);
    }
    try {
      var root = mapper.readTree(body);
      String code = root == null ? "" : root.path("error").path("code").asText();
      return ECONOMIC_CODES.contains(code)
          ? new ProviderFailure(ProviderFailure.http(status).category(), status, true) : ProviderFailure.http(status);
    } catch (JsonProcessingException invalid) {
      return ProviderFailure.http(status);
    }
  }
}

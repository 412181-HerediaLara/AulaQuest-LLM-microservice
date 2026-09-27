package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletResponse;

/**
 * Contrato de Retry-After de la HU #372 (TG-710): todo 429 con {@code error=quota_exceeded} trae la
 * cabecera Retry-After, positiva e igual al {@code retryAfter} del body. Aplica SOLO a
 * quota_exceeded: el 429 de budget_exceeded va sin Retry-After a propósito (CA3).
 */
final class QuotaRetryAfterContract {

  static final String QUOTA_EXCEEDED = "quota_exceeded";

  private QuotaRetryAfterContract() {}

  /**
   * @return {@code true} si la respuesta es un 429 de cuota diaria y, por lo tanto, se le exigió el
   *     contrato; {@code false} si el contrato no aplica
   */
  static boolean verify(MockHttpServletResponse response, ObjectMapper json) throws Exception {
    if (response.getStatus() != 429) {
      return false;
    }
    JsonNode body = json.readTree(response.getContentAsString());
    if (!QUOTA_EXCEEDED.equals(body.path("error").asText())) {
      return false;
    }
    String header = response.getHeader(HttpHeaders.RETRY_AFTER);
    assertThat(header)
        .as("un 429 quota_exceeded tiene que traer la cabecera Retry-After")
        .isNotNull();
    assertThat(body.path("retryAfter").isIntegralNumber())
        .as("un 429 quota_exceeded tiene que traer retryAfter numérico en el body")
        .isTrue();
    long retryAfter = body.path("retryAfter").asLong();
    assertThat(retryAfter).as("retryAfter tiene que ser > 0").isPositive();
    assertThat(header)
        .as("la cabecera Retry-After tiene que coincidir con retryAfter del body")
        .isEqualTo(String.valueOf(retryAfter));
    return true;
  }
}

package ar.edu.utn.frc.tup.piv.llm.provider.openai;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OpenAiEconomicFailureTest {
  private final ObjectMapper mapper = new ObjectMapper();

  @Test
  void onlyExplicitEconomicCodesProduceAnEconomicSignal() {
    assertTrue(OpenAiEconomicFailure.from(429, "{\"error\":{\"code\":\"insufficient_quota\"}}", mapper).economicExhausted());
    assertTrue(OpenAiEconomicFailure.from(402, "{\"error\":{\"code\":\"billing_hard_limit_reached\"}}", mapper).economicExhausted());
    assertEquals(ProviderFailure.http(402).category(),
        OpenAiEconomicFailure.from(402, "{\"error\":{\"code\":\"billing_hard_limit_reached\"}}", mapper).category());
    assertFalse(OpenAiEconomicFailure.from(429, "{\"error\":{\"code\":\"rate_limit_exceeded\",\"message\":\"insufficient_quota\"}}", mapper).economicExhausted());
    assertFalse(OpenAiEconomicFailure.from(401, "{\"error\":{\"code\":\"insufficient_quota\"}}", mapper).economicExhausted());
  }

  @Test
  void MalformedEmptyOrOversizedBodiesKeepTheExistingHttpClassification() {
    for (String body : new String[] {null, "", "null", "invalid", "{}", "x".repeat(17000)}) {
      assertEquals(ProviderFailure.http(429), OpenAiEconomicFailure.from(429, body, mapper));
    }
  }

  @Test
  void metadataDoesNotContainTheProviderMessageOrBody() {
    var failure = OpenAiEconomicFailure.from(429,
        "{\"error\":{\"code\":\"insufficient_quota\",\"message\":\"synthetic-private-value\"}}", mapper);
    assertFalse(failure.toString().contains("synthetic-private-value"));
    assertEquals(429, failure.httpStatus());
  }
}

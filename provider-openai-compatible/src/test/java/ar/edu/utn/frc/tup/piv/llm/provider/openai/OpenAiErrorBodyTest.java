package ar.edu.utn.frc.tup.piv.llm.provider.openai;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

class OpenAiErrorBodyTest {
  private final ObjectMapper mapper = new ObjectMapper();

  @Test
  void groqTpmRejectionIsRequestTooLargeWithItsSizeMessage() {
    String body = "{\"error\":{\"message\":\"Request too large for model `openai/gpt-oss-20b` in organization "
        + "`org_01abcdefghijklmnop` service tier `on_demand` on tokens per minute (TPM): Limit 8000, Requested 8188,"
        + " please reduce your message size and try again.\",\"type\":\"tokens\",\"code\":\"rate_limit_exceeded\"}}";

    var failure = OpenAiErrorBody.exception(413, body, mapper, "safe");

    assertEquals("PROVIDER_HTTP_413", failure.code());
    assertEquals("safe", failure.getMessage());
    assertEquals(ProviderFailureCategory.REQUEST_TOO_LARGE, failure.category());
    assertEquals(413, failure.metadata().httpStatus());
    assertTrue(failure.diagnostic().startsWith("type=tokens; code=rate_limit_exceeded; message=Request too large"));
    assertTrue(failure.diagnostic().contains("Limit 8000, Requested 8188"));
    assertFalse(failure.diagnostic().contains("org_01abcdefghijklmnop"));
  }

  @Test
  void contextLengthCodeOnA400IsRequestTooLarge() {
    String body = "{\"error\":{\"message\":\"This model's maximum context length is 8192 tokens. However, your "
        + "messages resulted in 9001 tokens.\",\"type\":\"invalid_request_error\",\"param\":\"messages\","
        + "\"code\":\"context_length_exceeded\"}}";

    var failure = OpenAiErrorBody.exception(400, body, mapper, "safe");

    assertEquals(ProviderFailureCategory.REQUEST_TOO_LARGE, failure.category());
    assertEquals(400, failure.metadata().httpStatus());
    assertTrue(failure.diagnostic().contains("maximum context length is 8192 tokens"));
  }

  @Test
  void otherRejectionsKeepTypeAndCodeButNeverTheMessage() {
    String body = "{\"error\":{\"message\":\"Invalid value near: synthetic-private-prompt\","
        + "\"type\":\"invalid_request_error\",\"code\":\"invalid_value\"}}";

    var failure = OpenAiErrorBody.exception(400, body, mapper, "safe");

    assertEquals(ProviderFailureCategory.INVALID_REQUEST, failure.category());
    assertEquals("type=invalid_request_error; code=invalid_value", failure.diagnostic());
  }

  @Test
  void economicSignalIsPreservedAndUnsafeOrMissingFieldsAreDropped() {
    var quota = OpenAiErrorBody.exception(429, "{\"error\":{\"code\":\"insufficient_quota\"}}", mapper, "safe");
    assertTrue(quota.metadata().economicExhausted());
    assertEquals("code=insufficient_quota", quota.diagnostic());

    var odd = OpenAiErrorBody.exception(400, "{\"error\":{\"code\":\"has spaces <script>\",\"type\":7}}", mapper, "s");
    assertEquals("type=7", odd.diagnostic());

    for (String body : new String[] {null, "", "not json", "{}", "{\"error\":\"text\"}", "{\"error\":{}}",
        "x".repeat(17000)}) {
      var failure = OpenAiErrorBody.exception(413, body, mapper, "safe");
      assertEquals(ProviderFailureCategory.REQUEST_TOO_LARGE, failure.category());
      assertNull(failure.diagnostic());
    }
  }
}

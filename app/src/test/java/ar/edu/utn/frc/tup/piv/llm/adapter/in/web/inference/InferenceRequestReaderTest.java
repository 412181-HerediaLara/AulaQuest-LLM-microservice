package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.inference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.inference.PracticalInferenceLimits;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

/** Validación del cuerpo exacto contra el contrato 0.2.0. */
class InferenceRequestReaderTest {
  private static final UUID ID = UUID.fromString("a0000000-0000-4000-8000-000000000001");
  private final InferenceRequestReader reader = new InferenceRequestReader(new ObjectMapper(),
      new PracticalInferenceLimits(2000, Duration.ofSeconds(60)), 2000);

  private static String body(String extra) {
    return "{\"contract_version\":1,\"inference_id\":\"" + ID + "\",\"purpose\":\"PRACTICAL_GRADER\","
        + "\"messages\":[{\"role\":\"system\",\"content\":\"s\"},{\"role\":\"user\",\"content\":\"u\"}],"
        + "\"response_format\":{\"type\":\"JSON_SCHEMA\",\"schema\":{\"type\":\"object\"}}" + extra + "}";
  }

  private InferenceRequest read(String json) {
    return reader.read(json.getBytes(StandardCharsets.UTF_8), ID);
  }

  private void rejects(String json) {
    assertThatThrownBy(() -> read(json)).isInstanceOf(InferenceRequestException.class)
        .extracting(e -> ((InferenceRequestException) e).code()).isEqualTo("validation_error");
  }

  @Test
  void aValidBodyIsReadWithItsExactHash() {
    var request = read(body(",\"evaluator_enabled\":true,\"external_reference\":\"a-1\","
        + "\"execution\":{\"max_output_tokens\":100,\"timeout_ms\":1000}"));

    assertThat(request.inferenceId()).isEqualTo(ID);
    assertThat(request.requestSha256()).hasSize(64);
    assertThat(request.evaluatorEnabled()).isTrue();
    assertThat(request.messages()).hasSize(2);
    assertThat(request.outputSchema()).isEqualTo("{\"type\":\"object\"}");
    assertThat(request.bounds().maxOutputTokens()).isEqualTo(100);
    assertThat(request.bounds().timeoutMs()).isEqualTo(1000L);
    assertThat(request.bounds().externalReference()).isEqualTo("a-1");
    assertThat(read(body("")).evaluatorEnabled()).isNull();
    assertThat(read(body(",\"evaluator_enabled\":null,\"external_reference\":null")).bounds().externalReference())
        .isNull();
    assertThat(read(body(" ")).requestSha256()).isNotEqualTo(read(body("")).requestSha256());
  }

  @Test
  void everyContractRuleIsChecked() {
    rejects("");
    rejects("{roto");
    rejects("[]");
    rejects(body("").replace("\"contract_version\":1", "\"contract_version\":2"));
    rejects(body("").replace("\"contract_version\":1", "\"contract_version\":\"1\""));
    rejects(body("").replace(ID.toString(), "no-uuid"));
    rejects(body("").replace(ID.toString(), UUID.randomUUID().toString()));
    rejects(body("").replace("PRACTICAL_GRADER", "OTRO"));
    rejects(body(",\"evaluator_enabled\":\"si\""));
    rejects(body(",\"external_reference\":\"" + "x".repeat(256) + "\""));
    rejects(body(",\"external_reference\":1"));
    rejects(body("").replace("\"role\":\"user\"", "\"role\":\"assistant\""));
    rejects(body("").replace("\"content\":\"u\"", "\"content\":\"\""));
    rejects(body("").replace("\"content\":\"u\"", "\"content\":1"));
    rejects(body("").replace("[{\"role\":\"system\",\"content\":\"s\"},{\"role\":\"user\",\"content\":\"u\"}]",
        "[]"));
    rejects(body("").replace("[{\"role\":\"system\",\"content\":\"s\"},{\"role\":\"user\",\"content\":\"u\"}]",
        "[{\"role\":\"system\",\"content\":\"s\"}]"));
    rejects(body("").replace("JSON_SCHEMA", "TEXT"));
    rejects(body("").replace("\"schema\":{\"type\":\"object\"}", "\"schema\":\"x\""));
    rejects(body(",\"execution\":{\"max_output_tokens\":0}"));
    rejects(body(",\"execution\":{\"max_output_tokens\":1.5}"));
    rejects(body(",\"execution\":{\"max_output_tokens\":3000000000}"));
    rejects(body(",\"execution\":{\"timeout_ms\":\"1\"}"));
    assertThat(read(body(",\"execution\":{\"max_output_tokens\":null,\"timeout_ms\":null}")).bounds()
        .maxOutputTokens()).isNull();
  }

  @Test
  void anOutputCapOverTheServiceCapIsClampedNotRejected() {
    // Practical pidió 4000 con un tope de 2048 y recibió 400 (2026-10-23).
    var request = read(body(",\"execution\":{\"max_output_tokens\":4000,\"timeout_ms\":15000}"));

    assertThat(request.bounds().maxOutputTokens()).isEqualTo(2000);
    assertThat(request.bounds().timeoutMs()).isEqualTo(15_000L);
    assertThat(read(body(",\"execution\":{\"max_output_tokens\":2000}")).bounds().maxOutputTokens())
        .isEqualTo(2000);
    assertThat(read(body(",\"execution\":{\"max_output_tokens\":1999}")).bounds().maxOutputTokens())
        .isEqualTo(1999);
  }

  @Test
  void aTimeoutAboveTheMaximumIsClampedNotRejected() {
    var request = read(body(",\"execution\":{\"timeout_ms\":600000}"));

    assertThat(request.bounds().timeoutMs()).isEqualTo(60_000L);
  }

  @Test
  void aBodyOverTheLimitIsTooLarge() {
    assertThatThrownBy(() -> read(body(",\"external_reference\":\"" + "x".repeat(2000) + "\"")))
        .isInstanceOf(InferenceRequestException.class)
        .satisfies(e -> {
          var failure = (InferenceRequestException) e;
          assertThat(failure.status()).isEqualTo(HttpStatus.PAYLOAD_TOO_LARGE);
          assertThat(failure.code()).isEqualTo("payload_too_large");
        });
    assertThatThrownBy(() -> reader.read(null, ID)).isInstanceOf(InferenceRequestException.class);
  }
}

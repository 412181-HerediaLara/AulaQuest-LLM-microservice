package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.inference;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.inference.PracticalInferenceService.View;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceCost;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceKey;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation.Detail;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation.FailureReason;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation.WaitReason;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceTimeline;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.ModelRun;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.SchemaViolation;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** La respuesta del contrato a partir de cada estado de la operación. */
class InferenceResponsesTest {
  private static final InferenceKey KEY = new InferenceKey("practical-challenge-service", UUID.randomUUID(),
      UUID.randomUUID());
  private static final InferenceTimeline TIMES = new InferenceTimeline(Instant.EPOCH, null, null, null);
  private final ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule())
      .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
      .setSerializationInclusion(JsonInclude.Include.NON_NULL);
  private final InferenceResponses responses = new InferenceResponses(mapper);
  private final InferenceOperation accepted = InferenceOperation.accepted(KEY, "h",
      new InferenceOperation.Payload("s", "u", "{}", BigDecimal.ONE));

  @Test
  void anAcceptedOperationHasNoOutputAndAnEstimatedMeasurement() throws Exception {
    var json = mapper.readTree(mapper.writeValueAsString(responses.of(new View(accepted, TIMES))));

    assertThat(json.path("contract_version").asInt()).isEqualTo(1);
    assertThat(json.path("inference_id").asText()).isEqualTo(KEY.inferenceId().toString());
    assertThat(json.path("request_sha256").asText()).isEqualTo("h");
    assertThat(json.path("status").asText()).isEqualTo("ACCEPTED");
    assertThat(json.path("cost").path("measurement").asText()).isEqualTo("ESTIMATED");
    assertThat(json.path("cost").has("estimated_usd")).isTrue();
    assertThat(json.path("created_at").asText()).isEqualTo("1970-01-01T00:00:00Z");
    assertThat(json.has("output")).isFalse();
    assertThat(json.has("failure")).isFalse();
  }

  @Test
  void aCompletedOperationCarriesTheParsedOutputAndTheRun() {
    var run = new ModelRun(new ModelRun.Model("fake", "m", "v1"), new ModelRun.Usage(3, 2, false),
        ModelRun.FinishReason.STOP);
    var done = accepted.dispatched().completed("{\"score\":1}", InferenceCost.charged(BigDecimal.ONE, true), run);

    var response = responses.of(new View(done, TIMES));

    assertThat(response.output().parsed().path("score").asInt()).isEqualTo(1);
    assertThat(response.output().schemaValid()).isTrue();
    assertThat(response.run().model().modelId()).isEqualTo("m");
    assertThat(response.run().usage().measurement()).isEqualTo("ESTIMATED");
    assertThat(response.run().finishReason()).isEqualTo("STOP");
    assertThat(response.run().cost().measurement()).isEqualTo("PROVIDER_REPORTED");
  }

  @Test
  void aFailedOperationKeepsTheRawTextWithoutParsing() {
    var failed = accepted.dispatched().failed(new Detail(null, FailureReason.SCHEMA_INVALID, "{\"score\":\"x\"}",
        List.of(new SchemaViolation("/score", "type")), new ModelRun(null, null, null)),
        InferenceCost.charged(BigDecimal.ONE, false));

    var response = responses.of(new View(failed, TIMES));

    assertThat(response.failure().reason()).isEqualTo("SCHEMA_INVALID");
    assertThat(response.failure().detail()).isNotBlank();
    assertThat(response.output().parsed()).isNull();
    assertThat(response.output().schemaValid()).isFalse();
    assertThat(response.output().schemaErrors()).containsExactly(new InferenceResponse.SchemaError("/score", "type"));
    assertThat(response.run().model()).isNull();
    assertThat(response.run().usage()).isNull();
    assertThat(response.run().finishReason()).isNull();
  }

  @Test
  void aWaitingOperationTellsWhy() {
    var waiting = accepted.waiting(WaitReason.BUDGET_EXHAUSTED);

    assertThat(responses.of(new View(waiting, TIMES)).waitingReason()).isEqualTo("BUDGET_EXHAUSTED");
    assertThat(responses.of(new View(accepted, TIMES)).waitingReason()).isNull();
    for (FailureReason reason : FailureReason.values()) {
      assertThat(reason.detail()).isNotBlank();
    }
  }

  @Test
  void aWaitingOperationHeldByThePolicyCarriesItsReasonAndDeadlineOnlyWhileWaiting() throws Exception {
    var until = Instant.parse("2026-11-13T12:00:00Z");
    var held = accepted.waiting(WaitReason.FUNCTION_REQUIRES_TEACHER_KEY, until);

    var json = mapper.readTree(mapper.writeValueAsString(responses.of(new View(held, TIMES))));

    assertThat(json.path("contract_version").asInt()).isEqualTo(1);
    assertThat(json.path("status").asText()).isEqualTo("WAITING");
    assertThat(json.path("waiting_reason").asText()).isEqualTo("FUNCTION_REQUIRES_TEACHER_KEY");
    assertThat(json.path("ai_hold_until").asText()).isEqualTo("2026-11-13T12:00:00Z");
    var plain = mapper.readTree(mapper.writeValueAsString(
        responses.of(new View(accepted.waiting(WaitReason.BUDGET_EXHAUSTED), TIMES))));
    assertThat(plain.has("ai_hold_until")).isFalse();
    var expired = mapper.readTree(mapper.writeValueAsString(responses.of(new View(held.holdExpired(), TIMES))));
    assertThat(expired.has("ai_hold_until")).isFalse();
    assertThat(expired.has("waiting_reason")).isFalse();
    assertThat(expired.path("failure").path("reason").asText()).isEqualTo("AI_UNAVAILABLE_MANUAL");
  }

  private com.fasterxml.jackson.databind.JsonNode receipt(ModelRun run) throws Exception {
    var done = accepted.dispatched().completed("{\"score\":1}", InferenceCost.charged(BigDecimal.ONE, true), run);
    return mapper.readTree(mapper.writeValueAsString(responses.of(new View(done, TIMES))));
  }

  @Test
  void aPersonalRunSaysPersonal() throws Exception {
    var run = new ModelRun(new ModelRun.Model("fake", "m", "v1"), new ModelRun.Usage(3, 2, true),
        ModelRun.FinishReason.STOP, ModelRun.Credential.personal());

    var json = receipt(run);

    assertThat(json.path("credential").path("scope").asText()).isEqualTo("PERSONAL");
    assertThat(json.path("credential").has("fallback_reason")).isFalse();
  }

  @Test
  void aFallbackRunSaysOrganizationAndWhy() throws Exception {
    for (ModelRun.FallbackReason reason : ModelRun.FallbackReason.values()) {
      var run = new ModelRun(new ModelRun.Model("fake", "m", "v1"), new ModelRun.Usage(3, 2, true),
          ModelRun.FinishReason.STOP, ModelRun.Credential.organization(reason));

      var json = receipt(run);

      assertThat(json.path("credential").path("scope").asText()).isEqualTo("ORGANIZATION");
      assertThat(json.path("credential").path("fallback_reason").asText()).isEqualTo(reason.name());
    }
  }

  @Test
  void theReceiptWithoutCredentialStaysValidForOldReaders() throws Exception {
    var run = new ModelRun(new ModelRun.Model("fake", "m", "v1"), new ModelRun.Usage(3, 2, true),
        ModelRun.FinishReason.STOP);

    var json = receipt(run);

    assertThat(json.has("credential")).isFalse();
    assertThat(json.path("model").path("model_id").asText()).isEqualTo("m");
    assertThat(json.path("finish_reason").asText()).isEqualTo("STOP");
    assertThat(json.path("usage").path("input_tokens").asInt()).isEqualTo(3);
  }

  @Test
  void onlyTheOrganizationKeyCanCarryAFallbackReason() {
    org.assertj.core.api.Assertions.assertThatThrownBy(() -> new ModelRun.Credential(ModelRun.Scope.PERSONAL,
        ModelRun.FallbackReason.NO_TEACHER_KEY)).isInstanceOf(IllegalArgumentException.class);
    org.assertj.core.api.Assertions.assertThatThrownBy(() -> new ModelRun.Credential(null, null))
        .isInstanceOf(IllegalArgumentException.class);
  }
}

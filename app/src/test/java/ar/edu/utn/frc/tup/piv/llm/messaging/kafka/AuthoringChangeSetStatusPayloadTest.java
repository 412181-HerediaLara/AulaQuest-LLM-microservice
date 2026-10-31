package ar.edu.utn.frc.tup.piv.llm.messaging.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Pins the wire of the authoring status events: snake_case names, nulls omitted and the event
 * type derived from the status. */
class AuthoringChangeSetStatusPayloadTest {

  private static final String SHA = "b".repeat(64);

  private final ObjectMapper json = new ObjectMapper();

  private static AuthoringChangeSetStatusPayload ready() {
    return new AuthoringChangeSetStatusPayload(
        UUID.randomUUID(),
        UUID.randomUUID(),
        UUID.randomUUID(),
        AuthoringChangeSetStatusPayload.READY,
        null,
        SHA);
  }

  private static AuthoringChangeSetStatusPayload failed() {
    return new AuthoringChangeSetStatusPayload(
        UUID.randomUUID(),
        UUID.randomUUID(),
        UUID.randomUUID(),
        AuthoringChangeSetStatusPayload.FAILED,
        "ATTEMPTS_EXHAUSTED",
        null);
  }

  private static List<String> fields(JsonNode node) {
    List<String> names = new ArrayList<>();
    node.fieldNames().forEachRemaining(names::add);
    return names;
  }

  @Test
  void theEventTypeFollowsTheStatus() {
    assertThat(ready().eventType()).isEqualTo(AuthoringChangeSetStatusPayload.READY_EVENT);
    assertThat(failed().eventType()).isEqualTo(AuthoringChangeSetStatusPayload.FAILED_EVENT);
  }

  @Test
  void aReadyPayloadCarriesTheHashAndNeverAFailureCode() {
    AuthoringChangeSetStatusPayload payload = ready();

    JsonNode wire = json.valueToTree(payload);

    assertThat(fields(wire))
        .containsExactlyInAnyOrder(
            "request_id", "course_cohort_id", "challenge_id", "status", "change_set_sha256");
    assertThat(wire.get("status").asText()).isEqualTo("READY");
    assertThat(wire.get("change_set_sha256").asText()).isEqualTo(SHA);
    assertThat(wire.get("challenge_id").asText()).isEqualTo(payload.challengeId().toString());
  }

  @Test
  void aFailedPayloadCarriesTheFailureCodeAndNeverAHash() {
    JsonNode wire = json.valueToTree(failed());

    assertThat(fields(wire))
        .containsExactlyInAnyOrder(
            "request_id", "course_cohort_id", "challenge_id", "status", "failure_code");
    assertThat(wire.get("status").asText()).isEqualTo("FAILED");
    assertThat(wire.get("failure_code").asText()).isEqualTo("ATTEMPTS_EXHAUSTED");
  }
}

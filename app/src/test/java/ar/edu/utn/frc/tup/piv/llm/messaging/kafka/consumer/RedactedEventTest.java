package ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Qué se conserva de un aviso rechazado que puede traer datos de un alumno (US #4993, #5007). */
class RedactedEventTest {
  private static final String SECRET = "soy ana.perez@alumno.edu.ar y no entiendo mi recursión";
  private final ObjectMapper mapper = new ObjectMapper();
  private final UUID eventId = UUID.randomUUID();
  private final UUID attemptId = UUID.randomUUID();
  private final UUID cohortId = UUID.randomUUID();
  private final UUID learnerId = UUID.randomUUID();

  private String attemptClosed() {
    return "{\"event_id\":\"" + eventId + "\",\"event_type\":\"ATTEMPT_CLOSED\",\"payload\":{"
        + "\"attempt_id\":\"" + attemptId + "\",\"course_cohort_id\":\"" + cohortId + "\","
        + "\"learnerId\":\"" + learnerId + "\","
        + "\"transcript\":[{\"role\":\"student\",\"content\":\"" + SECRET + "\"}]}}";
  }

  private JsonNode metadataOf(String rawValue) throws Exception {
    return mapper.readTree(RedactedEvent.metadata(rawValue));
  }

  @Test
  void aWellFormedEventKeepsItsIdentifiersItsSizeAndItsHash() throws Exception {
    String raw = attemptClosed();

    JsonNode metadata = metadataOf(raw);

    assertThat(metadata.get("event_id").asText()).isEqualTo(eventId.toString());
    assertThat(metadata.get("event_type").asText()).isEqualTo("ATTEMPT_CLOSED");
    assertThat(metadata.get("attempt_id").asText()).isEqualTo(attemptId.toString());
    assertThat(metadata.get("course_cohort_id").asText()).isEqualTo(cohortId.toString());
    assertThat(metadata.get("size_bytes").asInt())
        .isEqualTo(raw.getBytes(java.nio.charset.StandardCharsets.UTF_8).length);
    assertThat(metadata.get("sha256").asText()).hasSize(64);
  }

  @Test
  void neitherTheTranscriptNorTheLearnerSurvive() {
    String metadata = RedactedEvent.metadata(attemptClosed());

    assertThat(metadata)
        .doesNotContain("ana.perez", "recursión", "transcript", "content")
        .doesNotContain(learnerId.toString(), "learnerId");
  }

  @Test
  void onlyTheSixKnownFieldsCanAppear() throws Exception {
    assertThat(metadataOf(attemptClosed()).fieldNames())
        .toIterable()
        .containsExactlyInAnyOrder(
            "event_id", "event_type", "attempt_id", "course_cohort_id", "size_bytes", "sha256");
  }

  /** Un identificador mal formado podría traer texto libre: no se copia. */
  @Test
  void aFieldThatDoesNotLookLikeWhatItShouldIsDropped() throws Exception {
    String raw =
        "{\"eventId\":\"" + SECRET + "\",\"eventType\":\"" + SECRET + "\",\"payload\":{"
            + "\"attemptId\":\"" + SECRET + "\",\"courseCohortId\":42}}";

    JsonNode metadata = metadataOf(raw);

    assertThat(metadata.fieldNames()).toIterable().containsExactlyInAnyOrder("size_bytes", "sha256");
    assertThat(metadata.toString()).doesNotContain("ana.perez");
  }

  @Test
  void aMalformedOrMissingEventKeepsOnlyItsSizeAndItsHash() throws Exception {
    JsonNode malformed = metadataOf("no es json { " + SECRET);
    JsonNode notAnObject = metadataOf("\"" + SECRET + "\"");
    JsonNode missing = metadataOf(null);
    JsonNode empty = metadataOf("");

    assertThat(malformed.fieldNames()).toIterable().containsExactlyInAnyOrder("size_bytes", "sha256");
    assertThat(malformed.toString()).doesNotContain("ana.perez");
    assertThat(notAnObject.fieldNames()).toIterable().containsExactlyInAnyOrder("size_bytes", "sha256");
    assertThat(missing.get("size_bytes").asInt()).isZero();
    assertThat(missing.get("sha256").asText()).isEqualTo(empty.get("sha256").asText());
  }

  /** La huella sirve para confirmar con el emisor de qué aviso se trata. */
  @Test
  void theSameEventAlwaysGivesTheSameHashAndADifferentOneDoesNot() throws Exception {
    assertThat(metadataOf(attemptClosed())).isEqualTo(metadataOf(attemptClosed()));
    assertThat(metadataOf(attemptClosed()).get("sha256").asText())
        .isNotEqualTo(metadataOf(attemptClosed() + " ").get("sha256").asText());
  }
}

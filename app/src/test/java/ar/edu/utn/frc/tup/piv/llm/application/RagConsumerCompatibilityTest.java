package ar.edu.utn.frc.tup.piv.llm.application;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialIndexingFailureReason;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.MaterialIndexedPayload;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.MaterialIndexingFailedPayload;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Fixtures de DTO de Courses 34076d7; no certifican su despliegue ni configuración externa. */
class RagConsumerCompatibilityTest {
  private final ObjectMapper mapper = new ObjectMapper()
      .setPropertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
      .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);

  @Test
  void currentSuccessPayloadRemainsReadableByTheCoursesRecord() throws Exception {
    UUID id = UUID.randomUUID();
    String json = mapper.writeValueAsString(new MaterialIndexedPayload(id.toString(), 1, UUID.randomUUID(), 3));
    var old = mapper.readValue(json, MaterialIndexed.class);
    assertThat(old).isEqualTo(new MaterialIndexed(id, 1, 3));
    assertThat(mapper.readTree(json).size()).isEqualTo(4);
  }

  @Test
  void allExistingFailureCodesRemainStringsReadableByCourses() throws Exception {
    UUID id = UUID.randomUUID();
    for (var reason : MaterialIndexingFailureReason.values()) {
      String json = mapper.writeValueAsString(
          new MaterialIndexingFailedPayload(id.toString(), 1, UUID.randomUUID(), reason));
      var old = mapper.readValue(json, MaterialIndexingFailed.class);
      assertThat(old).isEqualTo(new MaterialIndexingFailed(id, 1, reason.name()));
      assertThat(mapper.readTree(json).size()).isEqualTo(6);
    }
  }

  // Misma forma de LlmEvaluationEventPayloads de Courses; sin anotaciones adicionales.
  record MaterialIndexed(UUID materialId, int version, int chunkCount) { }
  record MaterialIndexingFailed(UUID materialId, int version, String failureReason) { }
}

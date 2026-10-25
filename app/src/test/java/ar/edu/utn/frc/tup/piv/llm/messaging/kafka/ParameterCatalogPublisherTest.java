package ar.edu.utn.frc.tup.piv.llm.messaging.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import ar.edu.utn.frc.tup.piv.llm.application.parameter.ParameterCatalog;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataAccessResourceFailureException;

class ParameterCatalogPublisherTest {
  private final KafkaEventProducer producer = mock(KafkaEventProducer.class);
  private final ParameterCatalogPublisher publisher = new ParameterCatalogPublisher(producer, "llm.events");

  @Test
  void declaresTheCatalogInLlmEventsWithTheT07KeyAndASnakeCasePayload() throws Exception {
    publisher.declare();

    var payload = ArgumentCaptor.forClass(Object.class);
    verify(producer).enqueue(eq("llm.events"), eq("T07_LLM"), eq("PARAMETER_CATALOG_DECLARED"), payload.capture());
    JsonNode json = new ObjectMapper().valueToTree(payload.getValue());
    assertThat(json.path("catalog_version").asInt()).isEqualTo(ParameterCatalog.CATALOG_VERSION);
    assertThat(json.has("organization_id")).isFalse();
    JsonNode first = json.path("parameters").get(0);
    assertThat(first.fieldNames()).toIterable().containsExactly("key", "parameter_type", "value_type",
        "default_value", "min_value", "max_value", "readiness");
    assertThat(first.path("key").asText()).startsWith("t07.");
  }

  @Test
  void aFailureToEnqueueDoesNotBreakTheStartup() {
    doThrow(new DataAccessResourceFailureException("synthetic")).when(producer)
        .enqueue(any(), any(), any(), any());

    assertThatCode(publisher::declare).doesNotThrowAnyException();
  }
}

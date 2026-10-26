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

  private JsonNode declared() {
    publisher.declare();
    var payload = ArgumentCaptor.forClass(Object.class);
    verify(producer).enqueue(eq("llm.events"), eq("T07_LLM"), eq("PARAMETER_CATALOG_DECLARED"), payload.capture());
    return new ObjectMapper().valueToTree(payload.getValue());
  }

  @Test
  void declaresTheCatalogInLlmEventsWithTheT07KeyAndTheBackofficeContractFields() {
    JsonNode json = declared();

    assertThat(json.fieldNames()).toIterable().containsExactly("owner_microservice", "catalog_version", "parameters");
    assertThat(json.path("owner_microservice").asText()).isEqualTo("T07_LLM");
    assertThat(json.path("catalog_version").asInt()).isEqualTo(ParameterCatalog.CATALOG_VERSION);
    assertThat(json.has("organization_id")).isFalse();
    JsonNode first = json.path("parameters").get(0);
    assertThat(first.fieldNames()).toIterable().containsExactly("param_key", "name", "description",
        "parameter_type", "value_type", "default_value", "validation_rules", "readiness");
    assertThat(first.path("param_key").asText()).startsWith("t07.");
  }

  @Test
  void validationRulesCarryOnlyMinAndMaxAndTheTextsAreInSpanish() {
    JsonNode first = declared().path("parameters").get(0);

    assertThat(first.path("validation_rules").fieldNames()).toIterable().containsExactly("min", "max");
    assertThat(first.path("validation_rules").path("min").asInt()).isZero();
    assertThat(first.path("validation_rules").path("max").asInt()).isEqualTo(1000);
    assertThat(first.path("name").asText()).isEqualTo("Máximo de mensajes por desafío");
    assertThat(first.path("default_value").asInt()).isEqualTo(15);
    assertThat(first.path("readiness").asText()).isEqualTo("READY");
  }

  @Test
  void everyEntryRespectsTheContractLimits() {
    JsonNode parameters = declared().path("parameters");

    assertThat(parameters.size()).isBetween(1, 100);
    parameters.forEach(entry -> {
      assertThat(entry.path("param_key").asText()).matches("^[a-zA-Z0-9_.-]+$").hasSizeLessThanOrEqualTo(50);
      assertThat(entry.path("value_type").asText()).isIn("INTEGER", "DECIMAL", "BOOLEAN", "STRING", "OBJECT", "ARRAY");
      assertThat(entry.path("parameter_type").asText()).isIn("SYSTEM", "COURSE");
    });
  }

  @Test
  void aFailureToEnqueueDoesNotBreakTheStartup() {
    doThrow(new DataAccessResourceFailureException("synthetic")).when(producer)
        .enqueue(any(), any(), any(), any());

    assertThatCode(publisher::declare).doesNotThrowAnyException();
  }
}

package ar.edu.utn.frc.tup.piv.llm.application.worker;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialIndexingFailureReason;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.MaterialIndexedPayload;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.MaterialIndexingFailedPayload;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * El contrato de plataforma (contratos-kafka v8/v9) exige snake_case en el cable de los eventos que
 * publica llm-service. Este test fija las claves exactas del payload de los dos eventos de resultado
 * de la ingesta, que de otra forma viajarían en el camelCase por defecto de Jackson.
 */
class MaterialIngestionEventWireTest {

  private static final ObjectMapper JSON = new ObjectMapper();

  @Test
  void materialIndexedTravelsInSnakeCase() throws Exception {
    JsonNode json =
        JSON.readTree(
            JSON.writeValueAsString(
                new MaterialIndexedPayload("m-1", 2, UUID.randomUUID(), 7)));

    assertThat(fieldNames(json))
        .containsExactlyInAnyOrder("material_id", "version", "course_cohort_id", "chunk_count");
  }

  @Test
  void materialIndexingFailedTravelsInSnakeCase() throws Exception {
    JsonNode json =
        JSON.readTree(
            JSON.writeValueAsString(
                new MaterialIndexingFailedPayload(
                    "m-1", 2, UUID.randomUUID(), MaterialIndexingFailureReason.OBJECT_NOT_FOUND,
                    "DOCUMENT_PASSWORD_PROTECTED", "Archivo cifrado")));

    assertThat(fieldNames(json))
        .containsExactlyInAnyOrder(
            "material_id", "version", "course_cohort_id", "failure_reason", "sub_reason", "human_hint");
    assertThat(json.path("sub_reason").asText()).isEqualTo("DOCUMENT_PASSWORD_PROTECTED");
    assertThat(json.path("human_hint").asText()).isEqualTo("Archivo cifrado");
  }

  private static Set<String> fieldNames(JsonNode json) {
    Set<String> names = new LinkedHashSet<>();
    json.fieldNames().forEachRemaining(names::add);
    return names;
  }
}

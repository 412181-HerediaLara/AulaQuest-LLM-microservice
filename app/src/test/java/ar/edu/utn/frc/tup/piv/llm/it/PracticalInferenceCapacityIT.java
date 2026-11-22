package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.ProviderBreakers;
import ar.edu.utn.frc.tup.piv.llm.application.worker.PracticalInferenceWorker;
import ar.edu.utn.frc.tup.piv.llm.provider.fake.FakeProviderAdapter;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Inferencia de Desafíos Prácticos con las palancas de capacidad encendidas,
 * contra Postgres real: aviso por evento del estado terminal y ventana de
 * reintento medida desde el primer fallo del proveedor. */
@TestPropertySource(properties = {
    "llm.inference.practical.enabled=true",
    "llm.inference.practical.poll-delay-ms=3600000",
    "llm.inference.practical.reconcile-delay-ms=3600000",
    "llm.inference.practical.events.enabled=true",
    "llm.inference.practical.provider-retry-window-from-first-failure=true",
    "llm.evaluation.max-output-tokens=5",
    // La calibración hereda el tope del evaluador y exige 512 como mínimo: sin fijarlo, el 5 de arriba
    // impide levantar el contexto.
    "llm.calibration.max-output-tokens=8192"})
class PracticalInferenceCapacityIT extends AbstractIntegrationIT {
  private static final String SCHEMA = "{\"type\":\"object\",\"additionalProperties\":false,\"required\":[\"score\"],"
      + "\"properties\":{\"score\":{\"type\":\"integer\",\"minimum\":0,\"maximum\":100}}}";

  @Autowired private PracticalInferenceWorker worker;
  @Autowired private GatewayExecutor executor;

  @BeforeEach
  void practicalModel() {
    seedFakeFunctionAssignment("practical_grader", FakeProviderAdapter.PRACTICAL_GRADER_MODEL_ID);
  }

  @AfterEach
  void closeTheBreaker() {
    ((ProviderBreakers) ReflectionTestUtils.getField(executor, "breakers")).of("fake|practical_grader").reset();
  }

  private static String base(UUID course) {
    return "/api/llm/v1/courses/" + course + "/inferences";
  }

  private static String body(UUID id, String evidence) {
    return "{\"contract_version\":1,\"inference_id\":\"" + id + "\",\"purpose\":\"PRACTICAL_GRADER\""
        + ",\"evaluator_enabled\":true,\"external_reference\":\"attempt-1\",\"messages\":["
        + "{\"role\":\"system\",\"content\":\"Evaluá.\"},{\"role\":\"user\",\"content\":\"" + evidence + "\"}],"
        + "\"response_format\":{\"type\":\"JSON_SCHEMA\",\"schema\":" + SCHEMA + "},"
        + "\"execution\":{\"max_output_tokens\":5,\"timeout_ms\":30000}}";
  }

  private static MockHttpServletRequestBuilder asPractical(MockHttpServletRequestBuilder request) {
    return request.header("X-Principal-Type", "service")
        .header("X-Service-Id", "practical-challenge-service")
        .header("X-Service-Scopes", "MS,llm.inference.invoke")
        .header("X-Request-Id", "req-practical")
        .contentType(MediaType.APPLICATION_JSON);
  }

  private void accept(UUID course, UUID id, String evidence) throws Exception {
    mvc.perform(asPractical(post(base(course))).header("Idempotency-Key", id.toString())
        .content(body(id, evidence))).andExpect(status().isAccepted());
  }

  private String statusOf(UUID course, UUID id) throws Exception {
    return body(mvc.perform(asPractical(get(base(course) + "/" + id))).andExpect(status().isOk()))
        .path("status").asText();
  }

  private List<Map<String, Object>> events(UUID id) {
    return jdbc.queryForList("select event_type, topic, payload::text as payload from llm.event_outbox"
        + " where message_key = ? order by event_type", id.toString());
  }

  private void retryNow(UUID id) {
    jdbc.update("update llm.inference_operations set lease_until = now() - interval '1 second'"
        + " where inference_id = ?", id);
  }

  @Test
  void aCompletedInferenceIsAnnouncedOnceWithoutItsOutput() throws Exception {
    UUID course = UUID.randomUUID();
    UUID id = UUID.randomUUID();
    accept(course, id, "Compila; 2 de 2 tests pasan.");
    assertThat(events(id)).isEmpty();

    worker.dispatch();
    retryNow(id);
    worker.dispatch();

    assertThat(statusOf(course, id)).isEqualTo("COMPLETED");
    var announced = events(id);
    assertThat(announced).hasSize(1);
    assertThat(announced.get(0).get("event_type")).isEqualTo("INFERENCE_COMPLETED");
    assertThat(announced.get(0).get("topic")).isEqualTo("llm.events");
    // El outbox guarda solo el payload: el sobre se arma al publicar.
    JsonNode payload = new ObjectMapper().readTree((String) announced.get(0).get("payload"));
    assertThat(payload.path("inference_id").asText()).isEqualTo(id.toString());
    assertThat(payload.path("course_cohort_id").asText()).isEqualTo(course.toString());
    assertThat(payload.path("caller_service").asText()).isEqualTo("practical-challenge-service");
    assertThat(payload.path("status").asText()).isEqualTo("COMPLETED");
    assertThat(payload.path("external_reference").asText()).isEqualTo("attempt-1");
    assertThat(payload.has("failure_code")).isFalse();
    assertThat(payload.toString()).doesNotContain("score");
  }

  @Test
  void anOperationThatQueuedForLongWaitsOnItsFirstErrorAndFailsOnceItsOwnWindowEnds() throws Exception {
    UUID course = UUID.randomUUID();
    UUID id = UUID.randomUUID();
    accept(course, id, "MODO:HTTP_503");
    // Hizo fila 40 minutos sin llegar al proveedor: desde la aceptación ya habría vencido.
    jdbc.update("update llm.inference_operations set created_at = now() - interval '40 minutes'"
        + " where inference_id = ?", id);

    worker.dispatch();

    assertThat(statusOf(course, id)).isEqualTo("WAITING");
    assertThat(jdbc.queryForObject("select provider_wait_started_at is not null from llm.inference_operations"
        + " where inference_id = ?", Boolean.class, id)).isTrue();
    assertThat(events(id)).isEmpty();

    jdbc.update("update llm.inference_operations set provider_wait_started_at = now() - interval '26 minutes'"
        + " where inference_id = ?", id);
    retryNow(id);
    worker.dispatch();

    assertThat(statusOf(course, id)).isEqualTo("FAILED");
    var announced = events(id);
    assertThat(announced).hasSize(1);
    assertThat(announced.get(0).get("event_type")).isEqualTo("INFERENCE_FAILED");
    assertThat(new ObjectMapper().readTree((String) announced.get(0).get("payload"))
        .path("failure_code").asText()).isEqualTo("PROVIDER_ERROR");
  }
}

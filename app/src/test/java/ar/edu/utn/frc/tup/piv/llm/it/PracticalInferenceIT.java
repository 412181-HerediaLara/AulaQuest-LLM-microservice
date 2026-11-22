package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.InferenceOperationRepository;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.ProviderBreakers;
import ar.edu.utn.frc.tup.piv.llm.application.worker.PracticalInferenceWorker;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceKey;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation.WaitReason;
import ar.edu.utn.frc.tup.piv.llm.provider.fake.FakeProviderAdapter;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Inferencia para Desafíos Prácticos contra Postgres real y el proveedor fake
 * por el AI Gateway: la lista de pruebas compartidas acordada con Practical. */
@TestPropertySource(properties = {
    "llm.inference.practical.enabled=true",
    "llm.inference.practical.poll-delay-ms=3600000",
    "llm.inference.practical.reconcile-delay-ms=3600000",
    "llm.inference.practical.max-request-bytes=20000",
    "llm.inference.practical.budget.course-cap-usd=5",
    "llm.evaluation.max-output-tokens=5",
    // La calibración hereda el tope del evaluador y exige 512 como mínimo: sin fijarlo, el 5 de arriba
    // impide levantar el contexto.
    "llm.calibration.max-output-tokens=8192"})
class PracticalInferenceIT extends AbstractIntegrationIT {
  private static final String SCHEMA = "{\"type\":\"object\",\"additionalProperties\":false,\"required\":[\"score\"],"
      + "\"properties\":{\"score\":{\"type\":\"integer\",\"minimum\":0,\"maximum\":100}}}";

  @Autowired private PracticalInferenceWorker worker;
  @Autowired private InferenceOperationRepository operations;
  @Autowired private GatewayExecutor executor;

  @BeforeEach
  void practicalModel() {
    seedFakeFunctionAssignment("practical_grader", FakeProviderAdapter.PRACTICAL_GRADER_MODEL_ID);
  }

  // Los 5xx del fake cuentan para el breaker propio de la función: sin cerrarlo, un test dejaría
  // en espera a los siguientes.
  @AfterEach
  void closeTheBreaker() {
    ((ProviderBreakers) ReflectionTestUtils.getField(executor, "breakers")).of("fake|practical_grader").reset();
  }

  private static String base(UUID course) {
    return "/api/llm/v1/courses/" + course + "/inferences";
  }

  private static String body(UUID id, String evidence, String enabled) {
    String flag = enabled == null ? "" : ",\"evaluator_enabled\":" + enabled;
    return "{\"contract_version\":1,\"inference_id\":\"" + id + "\",\"purpose\":\"PRACTICAL_GRADER\"" + flag
        + ",\"external_reference\":\"attempt-1\",\"messages\":[{\"role\":\"system\",\"content\":\"Evaluá.\"},"
        + "{\"role\":\"user\",\"content\":\"" + evidence + "\"}],\"response_format\":{\"type\":\"JSON_SCHEMA\","
        + "\"schema\":" + SCHEMA + "},\"execution\":{\"max_output_tokens\":5,\"timeout_ms\":30000}}";
  }

  private static String body(UUID id, String evidence) {
    return body(id, evidence, "true");
  }

  private static MockHttpServletRequestBuilder asPractical(MockHttpServletRequestBuilder request) {
    return request.header("X-Principal-Type", "service")
        .header("X-Service-Id", "practical-challenge-service")
        .header("X-Service-Scopes", "MS,llm.inference.invoke")
        .header("X-Request-Id", "req-practical")
        .header("traceparent", "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01")
        .contentType(MediaType.APPLICATION_JSON);
  }

  private MockHttpServletRequestBuilder create(UUID course, UUID id, String json) {
    return asPractical(post(base(course))).header("Idempotency-Key", id.toString()).content(json);
  }

  private JsonNode read(UUID course, UUID id) throws Exception {
    return body(mvc.perform(asPractical(get(base(course) + "/" + id))).andExpect(status().isOk()));
  }

  private int modelCalls(UUID course) {
    return jdbc.queryForObject("select count(*) from llm.ai_call_log where domain = 'practical_grader'"
        + " and course_cohort_id = ?", Integer.class, course);
  }

  private String reservation(UUID course, UUID id) {
    return jdbc.queryForObject("select state from llm.inference_budget_reservations where course_cohort_id = ?"
        + " and inference_id = ?", String.class, course, id);
  }

  private static String sha256(String json) throws Exception {
    return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
        .digest(json.getBytes(StandardCharsets.UTF_8)));
  }

  @Test
  void anAcceptedRequestCompletesOnceAndAReplayReturnsItWithoutCallingTheModelAgain() throws Exception {
    UUID course = UUID.randomUUID();
    UUID id = UUID.randomUUID();
    String json = body(id, "Compila; 2 de 2 tests pasan.");

    var accepted = body(mvc.perform(create(course, id, json)).andExpect(status().isAccepted())
        .andExpect(header().string("Location", base(course) + "/" + id)));
    assertThat(accepted.path("status").asText()).isEqualTo("ACCEPTED");
    assertThat(accepted.path("request_sha256").asText()).isEqualTo(sha256(json));
    assertThat(accepted.path("cost").path("state").asText()).isEqualTo("NOT_CHARGED");
    assertThat(accepted.path("created_at").asText()).isNotBlank();

    worker.dispatch();
    var done = read(course, id);

    assertThat(done.path("status").asText()).isEqualTo("COMPLETED");
    assertThat(done.path("output").path("raw_text").asText()).isEqualTo("{\"score\":80}");
    assertThat(done.path("output").path("parsed").path("score").asInt()).isEqualTo(80);
    assertThat(done.path("output").path("schema_valid").asBoolean()).isTrue();
    assertThat(done.path("model").path("model_id").asText()).isEqualTo(FakeProviderAdapter.PRACTICAL_GRADER_MODEL_ID);
    assertThat(done.path("usage").path("measurement").asText()).isEqualTo("PROVIDER_REPORTED");
    assertThat(done.path("cost").path("state").asText()).isEqualTo("CHARGED");
    assertThat(done.path("finish_reason").asText()).isEqualTo("STOP");
    // The receipt says which key graded; the course has no teacher key, so the organization did.
    assertThat(done.path("credential").path("scope").asText()).isEqualTo("ORGANIZATION");
    assertThat(done.path("credential").path("fallback_reason").asText()).isEqualTo("NO_TEACHER_KEY");
    assertThat(jdbc.queryForMap("select credential_scope, fallback_reason from llm.inference_operations"
        + " where course_cohort_id = ? and inference_id = ?", course, id))
        .containsEntry("credential_scope", "ORGANIZATION").containsEntry("fallback_reason", "NO_TEACHER_KEY");
    assertThat(done.path("dispatched_at").asText()).isNotBlank();
    assertThat(done.path("completed_at").asText()).isNotBlank();
    assertThat(jdbc.queryForObject("select request_payload is null from llm.inference_operations"
        + " where inference_id = ?", Boolean.class, id)).isTrue();
    assertThat(reservation(course, id)).isEqualTo("SETTLED");
    assertThat(jdbc.queryForObject("select request_id from llm.ai_call_log where domain = 'practical_grader'"
        + " and course_cohort_id = ?", String.class, course)).isEqualTo("req-practical");
    assertThat(jdbc.queryForObject("select traceparent from llm.ai_call_log where domain = 'practical_grader'"
        + " and course_cohort_id = ?", String.class, course))
        .isEqualTo("00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01");

    mvc.perform(create(course, id, json)).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("COMPLETED"));
    worker.dispatch();
    assertThat(modelCalls(course)).isEqualTo(1);
  }

  @Test
  void theSameIdWithAnotherBodyIsRejectedAndConcurrentPostsCreateOneOperation() throws Exception {
    UUID course = UUID.randomUUID();
    UUID id = UUID.randomUUID();
    String json = body(id, "Compila.");
    var start = new CountDownLatch(1);
    List<Callable<Integer>> posts = new ArrayList<>();
    for (int i = 0; i < 8; i++) {
      posts.add(() -> {
        start.await();
        return mvc.perform(create(course, id, json)).andReturn().getResponse().getStatus();
      });
    }
    try (var pool = Executors.newFixedThreadPool(8)) {
      var futures = posts.stream().map(pool::submit).toList();
      start.countDown();
      List<Integer> statuses = new ArrayList<>();
      for (var future : futures) {
        statuses.add(future.get());
      }
      assertThat(statuses).containsOnly(200, 202);
      assertThat(statuses).filteredOn(code -> code == 202).hasSize(1);
    }
    assertThat(jdbc.queryForObject("select count(*) from llm.inference_operations where inference_id = ?",
        Integer.class, id)).isEqualTo(1);

    mvc.perform(create(course, id, body(id, "Otro cuerpo.")))
        .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.error").value("idempotency_key_reused"))
        .andExpect(jsonPath("$.request_id").value("req-practical"));
  }

  @Test
  void anInvalidOrTruncatedOutputFailsKeepingTheRawText() throws Exception {
    UUID course = UUID.randomUUID();
    UUID invalid = UUID.randomUUID();
    UUID truncated = UUID.randomUUID();
    mvc.perform(create(course, invalid, body(invalid, "MODO:INVALIDO"))).andExpect(status().isAccepted());
    mvc.perform(create(course, truncated, body(truncated, "MODO:LARGO"))).andExpect(status().isAccepted());

    worker.dispatch();

    var schemaInvalid = read(course, invalid);
    assertThat(schemaInvalid.path("status").asText()).isEqualTo("FAILED");
    assertThat(schemaInvalid.path("failure").path("reason").asText()).isEqualTo("SCHEMA_INVALID");
    assertThat(schemaInvalid.path("output").path("raw_text").asText()).isEqualTo("{\"score\":\"alto\"}");
    assertThat(schemaInvalid.path("output").path("schema_valid").asBoolean()).isFalse();
    assertThat(schemaInvalid.path("output").path("parsed").isNull()).isTrue();
    assertThat(schemaInvalid.path("output").path("schema_errors").get(0).path("path").asText()).isEqualTo("/score");
    var cut = read(course, truncated);
    assertThat(cut.path("failure").path("reason").asText()).isEqualTo("OUTPUT_TRUNCATED");
    assertThat(cut.path("output").path("raw_text").asText()).startsWith("{\"score\": 80");
    assertThat(cut.path("finish_reason").asText()).isEqualTo("LENGTH");
    assertThat(cut.path("cost").path("state").asText()).isEqualTo("CHARGED");
  }

  @Test
  void theFlagTheCourseModeAndTheModelAreCheckedWithoutStoringState() throws Exception {
    UUID course = UUID.randomUUID();
    UUID id = UUID.randomUUID();
    mvc.perform(create(course, id, body(id, "x", null)))
        .andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("evaluator_disabled"));
    mvc.perform(create(course, id, body(id, "x", "false")))
        .andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("evaluator_disabled"));
    when(modes.modeOf(course)).thenReturn(CourseAiMode.NO_AI);
    mvc.perform(create(course, id, body(id, "x")))
        .andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("ai_disabled"));
    when(modes.modeOf(course)).thenReturn(CourseAiMode.UNKNOWN);
    mvc.perform(create(course, id, body(id, "x"))).andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.error").value("course_mode_unavailable")).andExpect(header().string("Retry-After", "30"));
    when(modes.modeOf(course)).thenReturn(CourseAiMode.AI_ENABLED);
    jdbc.update("update llm.function_model_config set enabled = false where function = 'practical_grader'");
    mvc.perform(create(course, id, body(id, "x")))
        .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.error").value("model_unavailable"));
    jdbc.update("update llm.function_model_config set enabled = true where function = 'practical_grader'");

    assertThat(jdbc.queryForObject("select count(*) from llm.inference_operations where course_cohort_id = ?",
        Integer.class, course)).isZero();
    mvc.perform(create(course, id, body(id, "x"))).andExpect(status().isAccepted());
  }

  @Test
  void anAcceptedOperationWaitsWhileCoursesIsDownAndFailsWhenTheBudgetIsGone() throws Exception {
    UUID course = UUID.randomUUID();
    UUID id = UUID.randomUUID();
    String json = body(id, "Compila.");
    mvc.perform(create(course, id, json)).andExpect(status().isAccepted());
    when(modes.modeOf(course)).thenReturn(CourseAiMode.UNKNOWN);
    worker.dispatch();
    var waiting = read(course, id);
    assertThat(waiting.path("status").asText()).isEqualTo("WAITING");
    assertThat(waiting.path("waiting_reason").asText()).isEqualTo("COURSE_MODE_UNAVAILABLE");

    when(modes.modeOf(course)).thenReturn(CourseAiMode.AI_ENABLED);
    jdbc.update("update llm.inference_budget_reservations set state = 'RELEASED' where inference_id = ?", id);
    jdbc.update("insert into llm.inference_budget_reservations (caller_service, course_cohort_id, inference_id,"
        + " reserved_usd) values ('practical-challenge-service', ?, ?, 6)", course, UUID.randomUUID());
    mvc.perform(create(course, id, json)).andExpect(status().isOk());
    worker.dispatch();
    // Running out of budget never leaves the operation waiting: it fails and the caller decides.
    var exhausted = read(course, id);
    assertThat(exhausted.path("status").asText()).isEqualTo("FAILED");
    assertThat(exhausted.path("failure").path("reason").asText()).isEqualTo("BUDGET_EXHAUSTED");
    assertThat(modelCalls(course)).isZero();

    UUID other = UUID.randomUUID();
    mvc.perform(create(course, other, body(other, "x"))).andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.error").value("budget_exhausted"));
    jdbc.update("delete from llm.inference_budget_reservations where course_cohort_id = ? and reserved_usd = 6",
        course);
    UUID retried = UUID.randomUUID();
    mvc.perform(create(course, retried, body(retried, "Compila."))).andExpect(status().isAccepted());
    worker.dispatch();
    assertThat(read(course, retried).path("status").asText()).isEqualTo("COMPLETED");
  }

  @Test
  void aDispatchTheProviderDidNotServeWaitsAndResumesWithTheSameId() throws Exception {
    UUID course = UUID.randomUUID();
    UUID id = UUID.randomUUID();
    mvc.perform(create(course, id, body(id, "Compila."))).andExpect(status().isAccepted());
    var key = new InferenceKey("practical-challenge-service", course, id);
    var dispatched = operations.find(key).orElseThrow().dispatched();
    assertThat(operations.replace(operations.find(key).orElseThrow(), dispatched)).isTrue();
    // El proveedor respondió 429 (o el breaker propio estaba abierto): no generó nada.
    assertThat(operations.replace(dispatched, dispatched.waiting(WaitReason.MODEL_UNAVAILABLE))).isTrue();

    var waiting = read(course, id);
    assertThat(waiting.path("status").asText()).isEqualTo("WAITING");
    assertThat(waiting.path("waiting_reason").asText()).isEqualTo("MODEL_UNAVAILABLE");
    assertThat(waiting.path("failure").isMissingNode() || waiting.path("failure").isNull()).isTrue();

    jdbc.update("update llm.inference_operations set lease_until = now() - interval '1 second'"
        + " where inference_id = ?", id);
    worker.dispatch();

    assertThat(read(course, id).path("status").asText()).isEqualTo("COMPLETED");
    assertThat(modelCalls(course)).isEqualTo(1);
  }

  private void retryNow(UUID id) {
    jdbc.update("update llm.inference_operations set lease_until = now() - interval '1 second'"
        + " where inference_id = ?", id);
  }

  @Test
  void aProviderRefusalOfTheRequestFailsAtOnceWithoutRetryingAndReleasesTheReservation() throws Exception {
    UUID course = UUID.randomUUID();
    UUID id = UUID.randomUUID();
    mvc.perform(create(course, id, body(id, "MODO:HTTP_422"))).andExpect(status().isAccepted());

    worker.dispatch();
    var failed = read(course, id);

    assertThat(failed.path("status").asText()).isEqualTo("FAILED");
    assertThat(failed.path("failure").path("reason").asText()).isEqualTo("PROVIDER_ERROR");
    assertThat(failed.path("failure").path("detail").asText()).contains("HTTP 422").doesNotContain("MODO");
    assertThat(reservation(course, id)).isEqualTo("RELEASED");
    retryNow(id);
    worker.dispatch();
    assertThat(modelCalls(course)).isEqualTo(1);
  }

  @Test
  void aServerErrorWaitsAndTheSameIdCompletesOnceTheProviderRecovers() throws Exception {
    UUID course = UUID.randomUUID();
    UUID id = UUID.randomUUID();
    mvc.perform(create(course, id, body(id, "MODO:HTTP_502"))).andExpect(status().isAccepted());

    worker.dispatch();
    var waiting = read(course, id);

    assertThat(waiting.path("status").asText()).isEqualTo("WAITING");
    assertThat(waiting.path("waiting_reason").asText()).isEqualTo("MODEL_UNAVAILABLE");
    assertThat(waiting.path("failure").isMissingNode() || waiting.path("failure").isNull()).isTrue();
    // El proveedor se recupera: el mismo pedido ya no dispara la falla fake.
    jdbc.update("update llm.inference_operations set request_payload = replace(request_payload::text,"
        + " 'MODO:HTTP_502', 'ok')::jsonb where inference_id = ?", id);
    retryNow(id);
    worker.dispatch();

    assertThat(read(course, id).path("status").asText()).isEqualTo("COMPLETED");
    assertThat(modelCalls(course)).isEqualTo(2);
  }

  @Test
  void aServerErrorThatOutlastsTheRetryWindowFailsWithProviderError() throws Exception {
    UUID course = UUID.randomUUID();
    UUID id = UUID.randomUUID();
    mvc.perform(create(course, id, body(id, "MODO:HTTP_503"))).andExpect(status().isAccepted());
    worker.dispatch();
    assertThat(read(course, id).path("status").asText()).isEqualTo("WAITING");

    jdbc.update("update llm.inference_operations set created_at = now() - interval '26 minutes'"
        + " where inference_id = ?", id);
    retryNow(id);
    worker.dispatch();
    var failed = read(course, id);

    assertThat(failed.path("status").asText()).isEqualTo("FAILED");
    assertThat(failed.path("failure").path("reason").asText()).isEqualTo("PROVIDER_ERROR");
    assertThat(failed.path("failure").path("detail").asText()).contains("25 min");
    assertThat(modelCalls(course)).isEqualTo(1);
    assertThat(reservation(course, id)).isEqualTo("RELEASED");
  }

  @Test
  void aDispatchThatNeverClosedIsReconciledWithoutSendingItAgain() throws Exception {
    UUID course = UUID.randomUUID();
    UUID id = UUID.randomUUID();
    mvc.perform(create(course, id, body(id, "Compila."))).andExpect(status().isAccepted());
    // Proceso caído (o timeout) después de despachar: quedó DISPATCHED con el plazo vencido.
    jdbc.update("update llm.inference_operations set status = 'DISPATCHED', dispatched_at = now(),"
        + " lease_until = now() - interval '1 minute' where inference_id = ?", id);

    worker.dispatch();
    worker.reconcile();

    var unknown = read(course, id);
    assertThat(unknown.path("status").asText()).isEqualTo("OUTCOME_UNKNOWN");
    assertThat(unknown.path("cost").path("state").asText()).isEqualTo("UNCERTAIN");
    assertThat(reservation(course, id)).isEqualTo("RESERVED");
    assertThat(modelCalls(course)).isZero();
    // An uncertain operation can be cancelled now, so the caller can send it again under a new identity;
    // the cancellation releases its reservation and still never calls the model.
    mvc.perform(asPractical(post(base(course) + "/" + id + "/cancellation"))).andExpect(status().isOk());
    assertThat(read(course, id).path("status").asText()).isEqualTo("CANCELLED");
    assertThat(reservation(course, id)).isEqualTo("RELEASED");
    assertThat(modelCalls(course)).isZero();
  }

  @Test
  void cancellingIsIdempotentAndAnUnknownOperationIsNotFound() throws Exception {
    UUID course = UUID.randomUUID();
    UUID id = UUID.randomUUID();
    mvc.perform(create(course, id, body(id, "Compila."))).andExpect(status().isAccepted());

    mvc.perform(asPractical(post(base(course) + "/" + id + "/cancellation")))
        .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"));
    mvc.perform(asPractical(post(base(course) + "/" + id + "/cancellation")))
        .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"));
    assertThat(reservation(course, id)).isEqualTo("RELEASED");
    worker.dispatch();
    assertThat(modelCalls(course)).isZero();

    mvc.perform(asPractical(get(base(course) + "/" + UUID.randomUUID())))
        .andExpect(status().isNotFound()).andExpect(jsonPath("$.error").value("not_found"));
    mvc.perform(asPractical(get(base(UUID.randomUUID()) + "/" + id))).andExpect(status().isNotFound());
  }

  @Test
  void anExpiredOutputIsPurgedButTheIdempotencyMarkStays() throws Exception {
    UUID course = UUID.randomUUID();
    UUID id = UUID.randomUUID();
    String json = body(id, "Compila.");
    mvc.perform(create(course, id, json)).andExpect(status().isAccepted());
    worker.dispatch();
    jdbc.update("update llm.inference_operations set output_expires_at = now() - interval '1 day'"
        + " where inference_id = ?", id);

    worker.purge();

    var purged = read(course, id);
    assertThat(purged.path("status").asText()).isEqualTo("COMPLETED");
    assertThat(purged.has("output")).isFalse();
    assertThat(purged.path("output_purged_at").asText()).isNotBlank();
    mvc.perform(create(course, id, json)).andExpect(status().isOk());
    mvc.perform(create(course, id, body(id, "Otro."))).andExpect(status().isUnprocessableEntity());
  }

  @Test
  void anUnresolvedOperationIsDroppedWhenItsIdempotencyMarkExpires() throws Exception {
    UUID course = UUID.randomUUID();
    UUID id = UUID.randomUUID();
    mvc.perform(create(course, id, body(id, "Compila."))).andExpect(status().isAccepted());
    jdbc.update("update llm.inference_operations set status = 'OUTCOME_UNKNOWN',"
        + " idempotency_expires_at = now() - interval '1 day' where inference_id = ?", id);

    worker.purge();

    assertThat(jdbc.queryForObject("select count(*) from llm.inference_operations where inference_id = ?",
        Integer.class, id)).isZero();
    assertThat(jdbc.queryForObject("select count(*) from llm.inference_budget_reservations"
        + " where inference_id = ?", Integer.class, id)).isZero();
    mvc.perform(asPractical(get(base(course) + "/" + id))).andExpect(status().isNotFound());
  }

  @Test
  void anOutputCapOverTheServiceCapIsAcceptedAndRunsWithTheServiceCap() throws Exception {
    // Lo que manda Practical (4000 tokens, 15 s) contra un tope de 5: se recorta, no es un 400.
    UUID course = UUID.randomUUID();
    UUID id = UUID.randomUUID();
    String json = body(id, "Compila.").replace("\"max_output_tokens\":5,\"timeout_ms\":30000",
        "\"max_output_tokens\":4000,\"timeout_ms\":15000");
    assertThat(json).contains("\"max_output_tokens\":4000");

    mvc.perform(create(course, id, json)).andExpect(status().isAccepted());
    assertThat(jdbc.queryForObject("select (request_payload->>'max_output_tokens')::int from llm.inference_operations"
        + " where inference_id = ?", Integer.class, id)).isEqualTo(5);
    worker.dispatch();

    assertThat(read(course, id).path("status").asText()).isEqualTo("COMPLETED");
    assertThat(modelCalls(course)).isEqualTo(1);
  }

  @Test
  void anInvalidRequestOrCallerIsRejectedWithItsStableCode() throws Exception {
    UUID course = UUID.randomUUID();
    UUID id = UUID.randomUUID();
    mvc.perform(asPractical(post(base(course))).header("Idempotency-Key", UUID.randomUUID().toString())
        .content(body(id, "x"))).andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error").value("validation_error"));
    mvc.perform(create(course, id, body(id, "x").replace("PRACTICAL_GRADER", "WRITING_HELP")))
        .andExpect(status().isBadRequest());
    mvc.perform(create(course, id, body(id, "x").replace("\"minimum\":0,", "\"format\":\"int32\",")))
        .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.error").value("unsupported_response_schema"));
    // A timeout above the maximum is clamped to it, not rejected (in another course, since this one must
    // end without operations).
    UUID clampedCourse = UUID.randomUUID();
    UUID clamped = UUID.randomUUID();
    mvc.perform(create(clampedCourse, clamped,
        body(clamped, "x").replace("\"timeout_ms\":30000", "\"timeout_ms\":600000")))
        .andExpect(status().isAccepted());
    mvc.perform(create(course, id, "")).andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error").value("validation_error"));
    mvc.perform(create(course, id, body(id, "x".repeat(30_000))))
        .andExpect(status().isPayloadTooLarge()).andExpect(jsonPath("$.error").value("payload_too_large"));
    mvc.perform(post(base(course)).header("X-Principal-Type", "service")
        .header("X-Service-Id", "practical-challenge-service").header("X-Service-Scopes", "MS")
        .header("X-Request-Id", "r").header("Idempotency-Key", id.toString())
        .contentType(MediaType.APPLICATION_JSON).content(body(id, "x"))).andExpect(status().isUnauthorized());

    assertThat(jdbc.queryForObject("select count(*) from llm.inference_operations where course_cohort_id = ?",
        Integer.class, course)).isZero();
  }

  private void policy(String mode, int holdHours) {
    jdbc.update("insert into llm.function_availability_policy (organization_id, function, mode, ai_hold_hours)"
        + " values (?, 'practical_grader', ?, ?) on conflict (organization_id, function)"
        + " do update set mode = excluded.mode, ai_hold_hours = excluded.ai_hold_hours",
        ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID, mode, holdHours);
  }

  @AfterEach
  void dropThePolicy() {
    jdbc.update("delete from llm.function_availability_policy where function = 'practical_grader'");
  }

  @Test
  void aTeacherKeyOnlyPolicyWithoutKeyHoldsThePracticalAndTheDeadlineFailsItForManualReview() throws Exception {
    UUID course = UUID.randomUUID();
    ownCourse(course);
    UUID id = UUID.randomUUID();
    policy("TEACHER_KEY_ONLY", 48);

    var held = body(mvc.perform(create(course, id, body(id, "Compila."))).andExpect(status().isAccepted()));

    assertThat(held.path("status").asText()).isEqualTo("WAITING");
    assertThat(held.path("contract_version").asInt()).isEqualTo(1);
    assertThat(held.path("waiting_reason").asText()).isEqualTo("FUNCTION_REQUIRES_TEACHER_KEY");
    var until = java.time.Instant.parse(held.path("ai_hold_until").asText());
    assertThat(java.time.Duration.between(java.time.Instant.now(), until).toHours()).isBetween(46L, 48L);
    assertThat(jdbc.queryForObject("select count(*) from llm.inference_budget_reservations"
        + " where course_cohort_id = ?", Integer.class, course)).as("la política retiene antes de reservar").isZero();
    worker.dispatch();
    assertThat(read(course, id).path("status").asText()).isEqualTo("WAITING");
    assertThat(modelCalls(course)).isZero();

    worker.expireHolds();
    assertThat(read(course, id).path("status").asText()).as("antes del plazo no vence").isEqualTo("WAITING");
    jdbc.update("update llm.inference_operations set ai_hold_until = now() - interval '1 minute'"
        + " where inference_id = ?", id);
    worker.expireHolds();

    var failed = read(course, id);
    assertThat(failed.path("status").asText()).isEqualTo("FAILED");
    assertThat(failed.path("failure").path("reason").asText()).isEqualTo("AI_UNAVAILABLE_MANUAL");
    assertThat(failed.has("ai_hold_until")).isFalse();
    assertThat(failed.has("waiting_reason")).isFalse();
    assertThat(jdbc.queryForObject("select request_payload is null and completed_at is not null"
        + " and ai_hold_until is null from llm.inference_operations where inference_id = ?", Boolean.class, id))
        .isTrue();
    assertThat(modelCalls(course)).isZero();
  }

  @Test
  void aFunctionTurnedOffHoldsThePracticalAndRunsWhenItComesBackToTheOrganization() throws Exception {
    UUID course = UUID.randomUUID();
    ownCourse(course);
    UUID id = UUID.randomUUID();
    policy("OFF", 72);

    var held = body(mvc.perform(create(course, id, body(id, "Compila."))).andExpect(status().isAccepted()));
    assertThat(held.path("waiting_reason").asText()).isEqualTo("FUNCTION_OFF");
    assertThat(held.has("ai_hold_until")).isTrue();

    policy("ORGANIZATION", 72);
    retryNow(id);
    worker.dispatch();

    var done = read(course, id);
    assertThat(done.path("status").asText()).isEqualTo("COMPLETED");
    assertThat(done.has("ai_hold_until")).isFalse();
    assertThat(modelCalls(course)).isEqualTo(1);
  }

  @Test
  void withoutAPolicyRowTheAcceptanceIsTheSameAsBefore() throws Exception {
    UUID course = UUID.randomUUID();
    ownCourse(course);
    UUID id = UUID.randomUUID();

    var accepted = body(mvc.perform(create(course, id, body(id, "Compila."))).andExpect(status().isAccepted()));

    assertThat(accepted.path("status").asText()).isEqualTo("ACCEPTED");
    assertThat(accepted.has("ai_hold_until")).isFalse();
    assertThat(reservation(course, id)).isEqualTo("RESERVED");
  }
}

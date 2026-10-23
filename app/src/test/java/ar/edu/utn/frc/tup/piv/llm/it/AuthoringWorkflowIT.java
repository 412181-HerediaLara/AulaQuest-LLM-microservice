package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.AuthoringChangeSetProducer;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.AuthoringHashes;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.PracticalChangeSetJobRunner;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.ChangeSetJsonReader;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringChangeSet;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringFailureException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringOperation;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringOperationKind;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.SnapshotFile;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** Full durable flow with a replaced producer: POST, worker, GET. */
class AuthoringWorkflowIT extends AbstractIntegrationIT {
  private static final String SCOPE = "llm.generator.manage";
  private static final String SERVICE = "practical-challenge-service";
  private static final String TRACE =
      "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";

  @Autowired
  private PracticalChangeSetJobRunner runner;
  @Autowired
  private AuthoringHashes hashes;
  @Autowired
  private ChangeSetJsonReader reader;
  @MockitoBean
  private AuthoringChangeSetProducer producer;
  private final List<UUID> cohorts = new ArrayList<>();

  @AfterEach
  void cleanUp() {
    for (UUID cohort : cohorts) {
      jdbc.update("delete from llm.authoring_requests where course_cohort_id = ?", cohort);
    }
  }

  @Test
  void createsProcessesAndServesTheChangeSet() throws Exception {
    UUID cohort = UUID.randomUUID();
    cohorts.add(cohort);
    UUID challenge = UUID.randomUUID();
    String key = UUID.randomUUID().toString();
    SnapshotFile file = new SnapshotFile("README.md", "# Hola\n", hashes.sha256("# Hola\n"));
    String body = body(challenge, hashes.manifestSha256(List.of(file)), file);
    String base = "/api/llm/v1/courses/" + cohort + "/practical-change-set-requests";

    String created = mvc.perform(asService(post(base)).header("Idempotency-Key", key).content(body))
        .andExpect(status().isAccepted())
        .andExpect(jsonPath("$.status").value("PENDING"))
        .andReturn().getResponse().getContentAsString();
    UUID requestId = UUID.fromString(json.readTree(created).get("id").asText());

    mvc.perform(asService(get(base + "/" + requestId)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("PENDING"));

    String replay = mvc.perform(asService(post(base)).header("Idempotency-Key", key).content(body))
        .andExpect(status().isOk())
        .andReturn().getResponse().getContentAsString();
    assertThat(json.readTree(replay).get("id").asText()).isEqualTo(requestId.toString());

    when(producer.produce(any(), any()))
        .thenAnswer(invocation -> {
          AuthoringRequest request = invocation.getArgument(0);
          AuthoringChangeSet changeSet = new AuthoringChangeSet(
              1, request.id(), request.courseCohortId(), request.challengeId(),
              request.baseRevision(), request.snapshotSha256(), "Resumen",
              List.of(new AuthoringOperation(
                  AuthoringOperationKind.MODIFY, "README.md", file.sha256(), "# Hola 2\n")));
          String content = reader.write(changeSet);
          return new AuthoringChangeSetProducer.Produced(
              changeSet, content, hashes.sha256(content), null, "fake", "model");
        });
    for (int i = 0; i < 10; i++) {
      if (!runner.runNext()) {
        break;
      }
    }

    mvc.perform(asService(get(base + "/" + requestId)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("READY"));
    mvc.perform(asService(get(base + "/" + requestId + "/change-set")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.request_id").value(requestId.toString()))
        .andExpect(jsonPath("$.operations[0].path").value("README.md"));
  }

  @Test
  void persistsAFailedRequestAndExposesTheSafeFailure() throws Exception {
    UUID cohort = UUID.randomUUID();
    cohorts.add(cohort);
    UUID challenge = UUID.randomUUID();
    String key = UUID.randomUUID().toString();
    SnapshotFile file = new SnapshotFile("README.md", "# Hola\n", hashes.sha256("# Hola\n"));
    String body = body(challenge, hashes.manifestSha256(List.of(file)), file);
    String base = "/api/llm/v1/courses/" + cohort + "/practical-change-set-requests";

    String created = mvc.perform(asService(post(base)).header("Idempotency-Key", key).content(body))
        .andExpect(status().isAccepted())
        .andReturn().getResponse().getContentAsString();
    UUID requestId = UUID.fromString(json.readTree(created).get("id").asText());

    when(producer.produce(any(), any()))
        .thenThrow(new AuthoringFailureException("PROVIDER_REJECTED", "safe detail", false));
    for (int i = 0; i < 10; i++) {
      if (!runner.runNext()) {
        break;
      }
    }

    mvc.perform(asService(get(base + "/" + requestId)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("FAILED"))
        .andExpect(jsonPath("$.failure_code").value("PROVIDER_REJECTED"));
    mvc.perform(asService(get(base + "/" + requestId + "/change-set")))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.error").value("authoring_failed"))
        .andExpect(jsonPath("$.failure_code").value("PROVIDER_REJECTED"));
  }

  @Test
  void rejectsTheSameKeyWithAnotherPayload() throws Exception {
    UUID cohort = UUID.randomUUID();
    cohorts.add(cohort);
    UUID challenge = UUID.randomUUID();
    String key = UUID.randomUUID().toString();
    SnapshotFile file = new SnapshotFile("README.md", "# Hola\n", hashes.sha256("# Hola\n"));
    String body = body(challenge, hashes.manifestSha256(List.of(file)), file);
    String base = "/api/llm/v1/courses/" + cohort + "/practical-change-set-requests";

    mvc.perform(asService(post(base)).header("Idempotency-Key", key).content(body))
        .andExpect(status().isAccepted());
    String other = body.replace("Agregá validaciones", "Otra instrucción");
    mvc.perform(asService(post(base)).header("Idempotency-Key", key).content(other))
        .andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.error").value("idempotency_key_reused"));
  }

  @Test
  void rejectsAManifestHashThatDoesNotMatch() throws Exception {
    UUID cohort = UUID.randomUUID();
    cohorts.add(cohort);
    UUID challenge = UUID.randomUUID();
    SnapshotFile file = new SnapshotFile("README.md", "# Hola\n", hashes.sha256("# Hola\n"));
    String body = body(challenge, "0".repeat(64), file);
    String base = "/api/llm/v1/courses/" + cohort + "/practical-change-set-requests";

    mvc.perform(asService(post(base))
            .header("Idempotency-Key", UUID.randomUUID().toString())
            .content(body))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error").value("validation_error"));
  }

  private static String body(UUID challenge, String snapshotHash, SnapshotFile file) {
    return """
        {"challenge_id":"%s","base_revision":"abc","snapshot_sha256":"%s",
         "instruction":"Agregá validaciones",
         "snapshot":[{"path":"%s","content":"%s","sha256":"%s"}]}
        """.formatted(challenge, snapshotHash, file.path(),
            file.content().replace("\n", "\\n"), file.sha256());
  }

  private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder
      asService(
          org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request) {
    return request
        .header("X-Principal-Type", "service")
        .header("X-Service-Id", SERVICE)
        .header("X-Service-Scopes", SCOPE)
        .header("X-Delegated-User", TEACHER.toString())
        .header("X-Request-Id", "req-it")
        .header("traceparent", TRACE)
        .contentType(org.springframework.http.MediaType.APPLICATION_JSON);
  }
}

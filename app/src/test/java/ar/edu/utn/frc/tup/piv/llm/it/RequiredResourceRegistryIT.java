package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.application.requiredresource.RequiredResourceDeduplicationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseOwnershipPort;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** JDBC integration of the required-resource registry, HTTP surface and single
 * durable reservation. */
class RequiredResourceRegistryIT extends AbstractIntegrationIT {
  private static final UUID COHORT = UUID.randomUUID();
  private static final UUID CHALLENGE = UUID.randomUUID();
  private static final String TRACE =
      "00-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa-bbbbbbbbbbbbbbbb-01";
  private static final String SCOPE = "llm:required-resources:write";

  @MockitoBean
  private CourseOwnershipPort ownership;

  @Autowired
  private RequiredResourceDeduplicationPort deduplication;

  /** The real topic is not confirmed; tests bind a placeholder value. */
  @DynamicPropertySource
  static void requiredResourceTopic(DynamicPropertyRegistry registry) {
    registry.add("llm.kafka.required-resources.topic", () -> "it-required-resources");
  }

  @BeforeEach
  void cleanRegistry() {
    lenient()
        .when(ownership.verify(any(), any()))
        .thenAnswer(
            call -> TestOrganization.ID.equals(call.getArgument(1))
            ? CourseOwnershipPort.Ownership.OWNED
            : CourseOwnershipPort.Ownership.NOT_OWNED);
    jdbc.update("delete from llm.calibration_required_resource_activity");
    jdbc.update("delete from llm.calibration_required_resource_sync_batches");
    jdbc.update("delete from llm.calibration_required_resources");
  }

  @Test
  void syncRequiresCoursesScope() throws Exception {
    mvc.perform(post("/api/llm/internal/required-resources/sync")
            .header("X-Principal-Type", "service")
            .header("X-Service-Id", "course-service")
            .header("X-Organization-Id", TestOrganization.ID.toString())
            .header("X-Service-Scopes", "some.other.scope")
            .header("X-Request-Id", "req-1")
            .header("traceparent", TRACE)
            .contentType(MediaType.APPLICATION_JSON)
            .content(body(1, UUID.randomUUID(), true)))
        .andExpect(status().isForbidden());

    mvc.perform(post("/api/llm/internal/required-resources/sync")
            .header("X-Principal-Type", "service")
            .header("X-Service-Id", "course-service")
            .header("X-Organization-Id", TestOrganization.ID.toString())
            .header("X-Service-Scopes", SCOPE)
            .header("X-Request-Id", "req-2")
            .header("traceparent", TRACE)
            .contentType(MediaType.APPLICATION_JSON)
            .content(body(1, UUID.randomUUID(), true)))
        .andExpect(status().isOk());
  }

  @Test
  void syncWithoutRequestIdReturns400AndPersistsNothing() throws Exception {
    mvc.perform(post("/api/llm/internal/required-resources/sync")
            .header("X-Principal-Type", "service")
            .header("X-Service-Id", "course-service")
            .header("X-Organization-Id", TestOrganization.ID.toString())
            .header("X-Service-Scopes", SCOPE)
            .header("traceparent", TRACE)
            .contentType(MediaType.APPLICATION_JSON)
            .content(body(1, UUID.randomUUID(), true)))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("REQUIRED_CORRELATION_HEADER_MISSING"))
        .andExpect(jsonPath("$.header").value("X-Request-Id"));

    assertRegistryUntouched();
  }

  @Test
  void syncWithoutTraceparentReturns400AndPersistsNothing() throws Exception {
    mvc.perform(post("/api/llm/internal/required-resources/sync")
            .header("X-Principal-Type", "service")
            .header("X-Service-Id", "course-service")
            .header("X-Organization-Id", TestOrganization.ID.toString())
            .header("X-Service-Scopes", SCOPE)
            .header("X-Request-Id", "req-no-trace")
            .contentType(MediaType.APPLICATION_JSON)
            .content(body(1, UUID.randomUUID(), true)))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("REQUIRED_CORRELATION_HEADER_MISSING"))
        .andExpect(jsonPath("$.header").value("traceparent"));

    assertRegistryUntouched();
  }

  @Test
  void syncRegistersResourcesAndStatusReadsRegistry() throws Exception {
    performSyncBody(registryBody(1, UUID.randomUUID(), true)).andExpect(status().isOk());

    mvc.perform(get("/api/llm/courses/{courseId}/calibration-status", COHORT)
            .header("X-Principal-Type", "service")
            .header("X-Service-Id", "course-service")
            .header("X-Organization-Id", TestOrganization.ID.toString())
            .header("X-Service-Scopes", SCOPE))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.registered").value(true))
        .andExpect(jsonPath("$.calibration_state").value("NO_CALIBRATION"));

    mvc.perform(get("/api/llm/courses/{courseId}/challenges/{challengeId}/calibration-status",
            COHORT, UUID.randomUUID())
            .header("X-Principal-Type", "service")
            .header("X-Service-Id", "course-service")
            .header("X-Organization-Id", TestOrganization.ID.toString())
            .header("X-Service-Scopes", SCOPE))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.registered").value(false));

    mvc.perform(get("/api/llm/courses/{courseId}/required-resources", COHORT)
            .header("X-Principal-Type", "service")
            .header("X-Service-Id", "course-service")
            .header("X-Organization-Id", TestOrganization.ID.toString())
            .header("X-Service-Scopes", SCOPE))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.challenges[0].resource_id").value(CHALLENGE.toString()));
  }

  @Test
  void repeatedSnapshotWithDifferentBatchIdStaysIdempotent() throws Exception {
    performSync(1, UUID.randomUUID(), true).andExpect(status().isOk());
    // Same snapshotVersion (unique in V49) but a different syncBatchId: upsert-only, no violation.
    performSync(1, UUID.randomUUID(), true).andExpect(status().isOk());

    assertThat(jdbc.queryForObject(
        "select count(*) from llm.calibration_required_resources", Integer.class)).isEqualTo(1);
    assertThat(jdbc.queryForObject(
        "select count(*) from llm.calibration_required_resource_sync_batches",
        Integer.class)).isEqualTo(1);
  }

  @Test
  void sameVersionDivergentPayloadReturns409() throws Exception {
    jdbc.update("insert into llm.calibration_required_resources (resource_type,"
            + "external_resource_id,course_cohort_id,source_active,requires_calibration,"
            + "source_version) values ('CHALLENGE',?,?,true,true,1)",
        CHALLENGE, COHORT);

    mvc.perform(post("/api/llm/internal/required-resources/sync")
            .header("X-Principal-Type", "service")
            .header("X-Service-Id", "course-service")
            .header("X-Organization-Id", TestOrganization.ID.toString())
            .header("X-Service-Scopes", SCOPE)
            .header("X-Request-Id", "req-9")
            .header("traceparent", TRACE)
            .contentType(MediaType.APPLICATION_JSON)
            .content(body(1, UUID.randomUUID(), false)))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("REQUIRED_RESOURCE_VERSION_CONFLICT"));
  }

  @Test
  void singleDurableReservationRejectsDuplicateEventId() {
    UUID eventId = UUID.randomUUID();

    assertThat(deduplication.reserve(eventId, "REQUIRED_RESOURCE_CHANGED")).isTrue();
    assertThat(deduplication.reserve(eventId, "REQUIRED_RESOURCE_CHANGED")).isFalse();
  }

  private org.springframework.test.web.servlet.ResultActions performSync(
      long snapshotVersion, UUID batchId, boolean active) throws Exception {
    return performSyncBody(body(snapshotVersion, batchId, active));
  }

  private void assertRegistryUntouched() {
    assertThat(jdbc.queryForObject(
        "select count(*) from llm.calibration_required_resources", Integer.class)).isZero();
    assertThat(jdbc.queryForObject(
        "select count(*) from llm.calibration_required_resource_sync_batches",
        Integer.class)).isZero();
  }

  private org.springframework.test.web.servlet.ResultActions performSyncBody(String payload)
      throws Exception {
    return mvc.perform(post("/api/llm/internal/required-resources/sync")
        .header("X-Principal-Type", "service")
        .header("X-Service-Id", "courses-service")
        .header("X-Organization-Id", TestOrganization.ID.toString())
        .header("X-Service-Scopes", SCOPE)
        .header("X-Request-Id", "req-" + UUID.randomUUID())
        .header("traceparent", TRACE)
        .contentType(MediaType.APPLICATION_JSON)
        .content(payload));
  }

  private static String body(long snapshotVersion, UUID batchId, boolean active) {
    return "{\"sync_batch_id\":\"" + batchId + "\",\"snapshot_version\":" + snapshotVersion
        + ",\"items\":[{\"resource_type\":\"CHALLENGE\",\"resource_id\":\"" + CHALLENGE
        + "\",\"course_cohort_id\":\"" + COHORT + "\",\"source_active\":" + active
        + ",\"requires_calibration\":true,\"source_version\":1}]}";
  }

  private static String registryBody(long snapshotVersion, UUID batchId, boolean active) {
    return "{\"sync_batch_id\":\"" + batchId + "\",\"snapshot_version\":" + snapshotVersion
        + ",\"items\":["
        + "{\"resource_type\":\"COURSE\",\"resource_id\":\"" + COHORT + "\",\"course_cohort_id\":\""
        + COHORT + "\",\"source_active\":true,\"requires_calibration\":true,\"source_version\":1},"
        + "{\"resource_type\":\"CHALLENGE\",\"resource_id\":\"" + CHALLENGE
        + "\",\"course_cohort_id\":\"" + COHORT + "\",\"source_active\":" + active
        + ",\"requires_calibration\":true,\"source_version\":1}]}";
  }
}

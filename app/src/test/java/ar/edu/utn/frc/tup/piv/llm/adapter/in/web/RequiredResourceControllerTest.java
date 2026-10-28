package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.requiredresource.GetCalibrationStatusUseCase;
import ar.edu.utn.frc.tup.piv.llm.application.requiredresource.GetCalibrationStatusUseCase.Status;
import ar.edu.utn.frc.tup.piv.llm.application.requiredresource.ListRequiredResourcesUseCase;
import ar.edu.utn.frc.tup.piv.llm.application.requiredresource.ListRequiredResourcesUseCase.CourseResources;
import ar.edu.utn.frc.tup.piv.llm.application.requiredresource.ListRequiredResourcesUseCase.ResourceView;
import ar.edu.utn.frc.tup.piv.llm.application.requiredresource.SynchronizeRequiredResourceSnapshotUseCase;
import ar.edu.utn.frc.tup.piv.llm.application.requiredresource.SynchronizeRequiredResourceSnapshotUseCase.SyncInvalidException;
import ar.edu.utn.frc.tup.piv.llm.application.requiredresource.SynchronizeRequiredResourceSnapshotUseCase.VersionConflictException;
import ar.edu.utn.frc.tup.piv.llm.domain.requiredresource.RequiredResource;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.server.ResponseStatusException;

class RequiredResourceControllerTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID CHALLENGE = UUID.randomUUID();
  private final ListRequiredResourcesUseCase list = mock(ListRequiredResourcesUseCase.class);
  private final GetCalibrationStatusUseCase status = mock(GetCalibrationStatusUseCase.class);
  private final SynchronizeRequiredResourceSnapshotUseCase sync =
      mock(SynchronizeRequiredResourceSnapshotUseCase.class);
  private final GoldenSetAuthorization identity = mock(GoldenSetAuthorization.class);
  private final CourseAuthorization courses = mock(CourseAuthorization.class);
  private MockMvc mvc;

  @BeforeEach
  void setUp() {
    when(identity.requirePermittedUser()).thenReturn(mock(CallerIdentity.class));
    mvc = MockMvcBuilders.standaloneSetup(
            new RequiredResourceController(list, status, sync, identity, courses, "course-service"))
        .setControllerAdvice(new ApiExceptionHandler(), new RequiredResourceProblemHandler())
        .addPlaceholderValue("app.api.private-path", "/api/llm")
        .build();
  }

  @Test
  void listsRegisteredResources() throws Exception {
    when(list.execute(any(), any())).thenReturn(new CourseResources(
        COURSE, List.of(new ResourceView(COURSE, "ACTIVE")),
        List.of(new ResourceView(CHALLENGE, "NO_CALIBRATION"))));

    mvc.perform(get("/api/llm/courses/{courseId}/required-resources", COURSE))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.course_cohort_id").value(COURSE.toString()))
        .andExpect(jsonPath("$.courses[0].resource_id").value(COURSE.toString()))
        .andExpect(jsonPath("$.courses[0].calibration_state").value("ACTIVE"))
        .andExpect(jsonPath("$.challenges[0].calibration_state").value("NO_CALIBRATION"));
  }

  @Test
  void readsCourseAndChallengeStatus() throws Exception {
    UUID calibrationId = UUID.randomUUID();
    when(status.course(any())).thenReturn(new Status(true, "ACTIVE", calibrationId));
    when(status.execute(eq(RequiredResource.ResourceType.CHALLENGE), any(), any()))
        .thenReturn(new Status(false, "NO_CALIBRATION", null));

    mvc.perform(get("/api/llm/courses/{courseId}/calibration-status", COURSE))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.registered").value(true))
        .andExpect(jsonPath("$.effective_calibration_id").value(calibrationId.toString()))
        .andExpect(jsonPath("$.calibration_state").value("ACTIVE"));

    mvc.perform(
            get("/api/llm/courses/{courseId}/challenges/{challengeId}/calibration-status", COURSE,
                CHALLENGE))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.registered").value(false));
  }

  @Test
  void appliesSnapshotAndReturnsCount() throws Exception {
    when(sync.execute(any())).thenReturn(2);

    mvc.perform(post("/api/llm/internal/required-resources/sync")
            .header("X-Request-Id", "req-1")
            .header("traceparent", "00-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa-bbbbbbbbbbbbbbbb-01")
            .contentType(MediaType.APPLICATION_JSON)
            .content(validSyncBody()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$").value(2));
  }

  @Test
  void rejectsInvalidSyncBodyWith400() throws Exception {
    mvc.perform(post("/api/llm/internal/required-resources/sync")
            .header("X-Request-Id", "req-1")
            .header("traceparent", "00-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa-bbbbbbbbbbbbbbbb-01")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"sync_batch_id\":\"" + UUID.randomUUID() + "\",\"snapshot_version\":1}"))
        .andExpect(status().isBadRequest());
  }

  @Test
  void rejectsSyncWithoutRequestIdBeforePersisting() throws Exception {
    mvc.perform(post("/api/llm/internal/required-resources/sync")
            .header("traceparent", "00-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa-bbbbbbbbbbbbbbbb-01")
            .contentType(MediaType.APPLICATION_JSON)
            .content(validSyncBody()))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("REQUIRED_CORRELATION_HEADER_MISSING"))
        .andExpect(jsonPath("$.header").value("X-Request-Id"));

    verifyNoInteractions(sync);
  }

  @Test
  void rejectsSyncWithoutTraceparentBeforePersisting() throws Exception {
    mvc.perform(post("/api/llm/internal/required-resources/sync")
            .header("X-Request-Id", "req-1")
            .contentType(MediaType.APPLICATION_JSON)
            .content(validSyncBody()))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("REQUIRED_CORRELATION_HEADER_MISSING"))
        .andExpect(jsonPath("$.header").value("traceparent"));

    verifyNoInteractions(sync);
  }

  @Test
  void rejectsSyncWithBlankCorrelationHeaders() throws Exception {
    mvc.perform(post("/api/llm/internal/required-resources/sync")
            .header("X-Request-Id", "  ")
            .header("traceparent", "")
            .contentType(MediaType.APPLICATION_JSON)
            .content(validSyncBody()))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("REQUIRED_CORRELATION_HEADER_MISSING"));

    verifyNoInteractions(sync);
  }

  @Test
  void mapsInconsistentSnapshotTo400() throws Exception {
    when(sync.execute(any())).thenThrow(new SyncInvalidException("SYNC_BATCH_INVALID"));

    mvc.perform(post("/api/llm/internal/required-resources/sync")
            .header("X-Request-Id", "req-1")
            .header("traceparent", "00-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa-bbbbbbbbbbbbbbbb-01")
            .contentType(MediaType.APPLICATION_JSON)
            .content(validSyncBody()))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("SYNC_BATCH_INVALID"));
  }

  @Test
  void mapsVersionConflictTo409() throws Exception {
    when(sync.execute(any())).thenThrow(new VersionConflictException("REQUIRED_RESOURCE_VERSION_CONFLICT"));

    mvc.perform(post("/api/llm/internal/required-resources/sync")
            .header("X-Request-Id", "req-1")
            .header("traceparent", "00-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa-bbbbbbbbbbbbbbbb-01")
            .contentType(MediaType.APPLICATION_JSON)
            .content(validSyncBody()))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("REQUIRED_RESOURCE_VERSION_CONFLICT"));
  }

  @Test
  void mapsCalibrationReadFailureTo503() throws Exception {
    when(status.course(any())).thenThrow(new DataAccessResourceFailureException("db down"));

    mvc.perform(get("/api/llm/courses/{courseId}/calibration-status", COURSE))
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.code").value("CALIBRATION_STATUS_UNAVAILABLE"));
  }

  private static String validSyncBody() {
    return "{\"sync_batch_id\":\"" + UUID.randomUUID() + "\",\"snapshot_version\":1,\"items\":["
        + "{\"resource_type\":\"CHALLENGE\",\"resource_id\":\"" + CHALLENGE + "\","
        + "\"course_cohort_id\":\"" + COURSE + "\",\"source_active\":true,"
        + "\"requires_calibration\":true,\"source_version\":1}]}";
  }

  @Test
  void rejectsNonTeacherReadingRequiredResourcesWith403() throws Exception {
    doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "no docente"))
        .when(courses).requireCourseTeacher(eq(COURSE), any());

    mvc.perform(get("/api/llm/courses/{courseId}/required-resources", COURSE))
        .andExpect(status().isForbidden());
    verifyNoInteractions(list);
  }

  @Test
  void rejectsNonTeacherReadingCalibrationStatusWith403() throws Exception {
    doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "no docente"))
        .when(courses).requireCourseTeacher(eq(COURSE), any());

    mvc.perform(get("/api/llm/courses/{courseId}/calibration-status", COURSE))
        .andExpect(status().isForbidden());
    verifyNoInteractions(status);
  }
}

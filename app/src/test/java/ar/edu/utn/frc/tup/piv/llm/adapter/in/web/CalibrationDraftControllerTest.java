package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseMembershipFixtures.assertWriteForbidden;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.times;
import org.mockito.ArgumentCaptor;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseMembershipFixtures;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.calibration.CalibrationDraftService;
import ar.edu.utn.frc.tup.piv.llm.application.calibration.CalibrationResourceAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDraftPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillAuthorizationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDraftPort.ResourceSelection;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraft;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraft.DraftIdentity;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraft.DraftProgress;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraft.DraftScope;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraft.DraftTimestamps;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraft.TargetType;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraftState;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import org.springframework.web.server.ResponseStatusException;

class CalibrationDraftControllerTest {

  private CalibrationDraftService drafts;
  private GoldenSetAuthorization identity;
  private CalibrationDraftController controller;

  private final UUID courseId = UUID.randomUUID();
  private final UUID draftId = UUID.randomUUID();
  private final UUID userId = UUID.randomUUID();
  private final CallerIdentity actor = new CallerIdentity("gateway", userId, "req-1", "trace-1");

  private static MockHttpServletRequest headers(String idempotencyKey, String requestId, String traceparent) {
    MockHttpServletRequest headers = new MockHttpServletRequest();
    if (!idempotencyKey.isEmpty()) {
      headers.addHeader("Idempotency-Key", idempotencyKey);
    }
    if (!requestId.isEmpty()) {
      headers.addHeader("X-Request-Id", requestId);
    }
    headers.addHeader("traceparent", traceparent);
    return headers;
  }

  @BeforeEach
  void setUp() {
    drafts = mock(CalibrationDraftService.class);
    identity = mock(GoldenSetAuthorization.class);
    controller = new CalibrationDraftController(
        drafts, identity, authorizationFor(CourseMembershipFixtures.writerTeacher()));

    when(identity.requirePermittedUser()).thenReturn(actor);
  }

  private CalibrationDraft createDraft(long revision) {
    Instant now = Instant.now();
    return new CalibrationDraft(
        new DraftIdentity(draftId, new DraftScope(courseId, null), TargetType.COURSE, userId),
        new DraftProgress(revision, CalibrationDraftState.DRAFT, "{}"),
        new DraftTimestamps(now, now, null));
  }

  @Test
  void create_success_returns201WithLocation() {
    CalibrationDraft draft = createDraft(0);
    when(drafts.create(eq(courseId), any(), eq("{}"), any(), any())).thenReturn(draft);

    var req = new CalibrationDraftController.CreateDraftRequest(null, "{}", null);
    ResponseEntity<CalibrationDraftController.DraftResponse> response =
        controller.create(courseId, req, headers("idemp-key", "req-1", "trace-1"));

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
    assertThat(response.getHeaders().getLocation().toString())
        .isEqualTo("/api/llm/courses/" + courseId + "/calibration-drafts/" + draftId);
    assertThat(response.getBody().draftId()).isEqualTo(draftId);
  }

  @Test
  void create_selection_mapsImmutableReferences() {
    CalibrationDraft draft = createDraft(0);
    when(drafts.create(any(), any(), any(), any(), any())).thenReturn(draft);
    UUID challengeId = UUID.randomUUID();
    UUID rubricId = UUID.randomUUID();
    UUID goldenSetId = UUID.randomUUID();
    UUID skillVersionId = UUID.randomUUID();
    var selection = new CalibrationDraftController.DraftSelection(
        rubricId, goldenSetId, challengeId, List.of(skillVersionId));

    controller.create(courseId,
        new CalibrationDraftController.CreateDraftRequest(challengeId, "{}", selection),
        headers("idemp-key", "req-1", "trace-1"));

    verify(drafts).create(eq(courseId), eq(challengeId), eq("{}"),
        eq(new ResourceSelection(rubricId, goldenSetId, challengeId, List.of(skillVersionId))), any());
  }

  @Test
  void create_missingHeaders_throws400() {
    var req = new CalibrationDraftController.CreateDraftRequest(null, "{}", null);

    assertThatThrownBy(() -> controller.create(courseId, req, headers("", "req-1", "trace-1")))
        .isInstanceOf(CodedException.class)
        .satisfies(ex -> assertThat(LlmErrorCode.statusOf((CodedException) ex)).isEqualTo(HttpStatus.BAD_REQUEST));

    assertThatThrownBy(() -> controller.create(courseId, req, headers("idemp-key", "", "trace-1")))
        .isInstanceOf(CodedException.class)
        .satisfies(ex -> assertThat(LlmErrorCode.statusOf((CodedException) ex)).isEqualTo(HttpStatus.BAD_REQUEST));
  }

  @Test
  void get_success() {
    CalibrationDraft draft = createDraft(1);
    when(drafts.get(eq(courseId), eq(draftId), any())).thenReturn(draft);

    var response = controller.get(courseId, draftId, "req-1", "trace-1");

    assertThat(response.draftId()).isEqualTo(draftId);
    assertThat(response.revision()).isEqualTo(1);
  }

  @Test
  void get_foreignOrNonExistent_indistinguishable404() {
    when(drafts.get(eq(courseId), eq(draftId), any()))
        .thenThrow(new ResourceNotFoundException("CALIBRATION_RESOURCE_NOT_FOUND"));

    assertThatThrownBy(() -> controller.get(courseId, draftId, "req-1", "trace-1"))
        .isInstanceOf(ResourceNotFoundException.class)
        .hasMessage("CALIBRATION_RESOURCE_NOT_FOUND");
  }

  @Test
  void resources_readsResources() {
    CalibrationDraft draft = createDraft(1);
    when(drafts.get(eq(courseId), eq(draftId), any())).thenReturn(draft);

    UUID rubricId = UUID.randomUUID();
    UUID goldenId = UUID.randomUUID();
    when(drafts.getResourceSelection(eq(draftId), any()))
        .thenReturn(new ResourceSelection(rubricId, goldenId, null, List.of()));

    var response = controller.resources(courseId, draftId, "req-1", "trace-1");

    assertThat(response.rubricVersionId()).isEqualTo(rubricId);
    assertThat(response.goldenSetVersionId()).isEqualTo(goldenId);
  }

  @Test
  void update_success() {
    CalibrationDraft updated = createDraft(2);
    when(drafts.get(eq(courseId), eq(draftId), any())).thenReturn(updated);
    when(drafts.update(eq(draftId), eq(1L), eq("{\"updated\":true}"), any(), any())).thenReturn(updated);

    var req = new CalibrationDraftController.UpdateDraftRequest(1L, "{\"updated\":true}", null);
    var response = controller.update(courseId, draftId, req, headers("idemp-key", "req-1", "trace-1"));

    assertThat(response.revision()).isEqualTo(2);
  }

  @Test
  void updateResources_success_preservesBaselineAndMapsSelection() {
    CalibrationDraft current = createDraft(1);
    CalibrationDraft updated = createDraft(2);
    when(drafts.get(eq(courseId), eq(draftId), any())).thenReturn(current);
    when(drafts.update(eq(draftId), eq(1L), eq("{}"), any(), any())).thenReturn(updated);
    UUID rubricId = UUID.randomUUID();
    UUID goldenId = UUID.randomUUID();
    UUID skillId = UUID.randomUUID();
    var request = new CalibrationDraftController.ResourceUpdateRequest(1,
        new CalibrationDraftController.DraftSelection(rubricId, goldenId, null, List.of(skillId)));

    var response = controller.updateResources(courseId, draftId, request,
        headers("idemp-key", "req-1", "trace-1"));

    assertThat(response.revision()).isEqualTo(2);
    verify(drafts).update(eq(draftId), eq(1L), eq("{}"),
        eq(new ResourceSelection(rubricId, goldenId, null, List.of(skillId))), any());
  }

  @Test
  void updateResources_withoutSelectionClearsReferences() {
    CalibrationDraft current = createDraft(1);
    CalibrationDraft updated = createDraft(2);
    when(drafts.get(eq(courseId), eq(draftId), any())).thenReturn(current);
    when(drafts.update(eq(draftId), eq(1L), eq("{}"), eq(null), any())).thenReturn(updated);

    var response = controller.updateResources(courseId, draftId,
        new CalibrationDraftController.ResourceUpdateRequest(1, null),
        headers("idemp-key", "req-1", "trace-1"));

    assertThat(response.revision()).isEqualTo(2);
    verify(drafts).update(eq(draftId), eq(1L), eq("{}"), eq(null), any());
  }

  @Test
  void update_withSelectionMapsImmutableReferences() {
    CalibrationDraft current = createDraft(1);
    CalibrationDraft updated = createDraft(2);
    when(drafts.get(eq(courseId), eq(draftId), any())).thenReturn(current);
    when(drafts.update(eq(draftId), eq(1L), eq("{\"updated\":true}"), any(), any()))
        .thenReturn(updated);
    UUID rubricId = UUID.randomUUID();
    UUID goldenId = UUID.randomUUID();
    var request = new CalibrationDraftController.UpdateDraftRequest(1, "{\"updated\":true}",
        new CalibrationDraftController.DraftSelection(rubricId, goldenId, null, List.of()));

    var response = controller.update(courseId, draftId, request,
        headers("idemp-key", "req-1", "trace-1"));

    assertThat(response.revision()).isEqualTo(2);
    verify(drafts).update(eq(draftId), eq(1L), eq("{\"updated\":true}"),
        eq(new ResourceSelection(rubricId, goldenId, null, List.of())), any());
  }

  @Test
  void update_optimisticConflict_throwsIllegalState() {
    CalibrationDraft current = createDraft(1);
    when(drafts.get(eq(courseId), eq(draftId), any())).thenReturn(current);
    when(drafts.update(eq(draftId), eq(0L), any(), any(), any()))
        .thenThrow(new IllegalStateException("Calibration draft revision conflict"));

    var req = new CalibrationDraftController.UpdateDraftRequest(0L, "{}", null);
    assertThatThrownBy(() -> controller.update(courseId, draftId, req, headers("idemp-key", "req-1", "trace-1")))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("Calibration draft revision conflict");
  }

  @Test
  void uploadSkill_success_returns201() {
    MockMultipartFile file = new MockMultipartFile(
        "file", "skill.md", "text/markdown", "# Content".getBytes(StandardCharsets.UTF_8));

    UUID skillVer = UUID.randomUUID();
    when(drafts.uploadSkill(any())).thenReturn(new CalibrationDraftService.DraftSkillUploadResult(skillVer, 3L));

    var response = controller.uploadSkill(
        courseId, draftId, file, 2L, headers("idemp-key", "req-1", "trace-1"));

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
    assertThat(response.getBody().skillVersionId()).isEqualTo(skillVer);
    assertThat(response.getBody().revision()).isEqualTo(3L);
  }

  @Test
  void uploadSkill_usesDistinctKeysForMultipleSkillsInOneDraft() {
    MockMultipartFile file = new MockMultipartFile(
        "file", "skill.md", "text/markdown", "# Content".getBytes(StandardCharsets.UTF_8));
    when(drafts.uploadSkill(any())).thenReturn(
        new CalibrationDraftService.DraftSkillUploadResult(UUID.randomUUID(), 3L),
        new CalibrationDraftService.DraftSkillUploadResult(UUID.randomUUID(), 4L));

    controller.uploadSkill(courseId, draftId, file, 2L, headers("idemp-one", "req-1", "trace-1"));
    controller.uploadSkill(courseId, draftId, file, 3L, headers("idemp-two", "req-2", "trace-2"));

    ArgumentCaptor<CalibrationDraftService.DraftSkillUploadCommand> captor =
        ArgumentCaptor.forClass(CalibrationDraftService.DraftSkillUploadCommand.class);
    verify(drafts, times(2)).uploadSkill(captor.capture());
    var keys = captor.getAllValues().stream()
        .map(CalibrationDraftService.DraftSkillUploadCommand::skillKey).toList();
    assertThat(keys).hasSize(2).doesNotHaveDuplicates();
    assertThat(keys).allSatisfy(key -> assertThat(key).startsWith("draft-").hasSizeLessThanOrEqualTo(64));
  }

  @Test
  void uploadSkill_emptyFile_throws400() {
    MockMultipartFile emptyFile = new MockMultipartFile("file", new byte[0]);

    assertThatThrownBy(() -> controller.uploadSkill(
        courseId, draftId, emptyFile, 1L, headers("idemp-key", "req-1", "trace-1")))
        .isInstanceOf(CodedException.class)
        .satisfies(ex -> {
          CodedException rse = (CodedException) ex;
          assertThat(LlmErrorCode.statusOf(rse)).isEqualTo(HttpStatus.BAD_REQUEST);
          assertThat(rse.getMessage()).isEqualTo("SKILL_CONTENT_REJECTED");
        });
  }

  @Test
  void uploadSkill_readFailure_returns400WithoutAttaching() throws IOException {
    MultipartFile file = mock(MultipartFile.class);
    when(file.isEmpty()).thenReturn(false);
    when(file.getBytes()).thenThrow(new IOException("unreadable upload"));

    assertThatThrownBy(() -> controller.uploadSkill(
        courseId, draftId, file, 1L, headers("idemp-key", "req-1", "trace-1")))
        .isInstanceOf(CodedException.class)
        .satisfies(ex -> {
          var response = (CodedException) ex;
          assertThat(LlmErrorCode.statusOf(response)).isEqualTo(HttpStatus.BAD_REQUEST);
          assertThat(response.getMessage()).isEqualTo("SKILL_CONTENT_REJECTED");
        });

    verify(drafts, org.mockito.Mockito.never()).uploadSkill(any());
  }

  @Test
  void startRun_success_returns202Accepted() {
    UUID runId = UUID.randomUUID();
    Instant now = Instant.now();
    var runResponse = new ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationDraftRun(
        runId, courseId, "STAGE", "QUEUED", 0, UUID.randomUUID(), UUID.randomUUID(),
        UUID.randomUUID(), null, null, "MANUAL", now, null, null, null, null);

    UUID idemp = UUID.randomUUID();
    when(drafts.startRun(eq(courseId), eq(draftId), eq(idemp), any())).thenReturn(runResponse);

    var response = controller.startRun(courseId, draftId, headers(idemp.toString(), "req-1", "trace-1"));

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
    assertThat(response.getHeaders().getLocation().toString())
        .isEqualTo("/api/llm/courses/" + courseId + "/calibration-runs/" + runId);
    assertThat(response.getBody().id()).isEqualTo(runId);
  }

  @Test
  void startRun_forwardsSelectedModel() {
    UUID selected = UUID.randomUUID();
    UUID idemp = UUID.randomUUID();
    var run = new ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationDraftRun(
        UUID.randomUUID(), courseId, "STAGE", "QUEUED", 0, UUID.randomUUID(), UUID.randomUUID(),
        selected, null, null, "MANUAL", Instant.now(), null, null, null, null);
    when(drafts.startRun(eq(courseId), eq(draftId), eq(idemp), any(), eq(selected))).thenReturn(run);

    var response = controller.startRun(courseId, draftId,
        new CalibrationDraftController.StartRunRequest(selected), headers(idemp.toString(), "req-1", "trace-1"));

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
    assertThat(response.getBody().modelDeploymentId()).isEqualTo(selected);
  }

  @Test
  void readOnlyProfessorCannotCreateDraft() {
    when(drafts.create(eq(courseId), any(), any(), any(), any()))
        .thenThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "El actor no tiene permisos de escritura en este curso"));

    var req = new CalibrationDraftController.CreateDraftRequest(null, "{}", null);
    assertThatThrownBy(() -> controller.create(courseId, req, headers("idemp", "req", "trace")))
        .isInstanceOf(ResponseStatusException.class)
        .satisfies(ex -> assertThat(((ResponseStatusException) ex).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
  }

  @Test
  void readOnlyProfessorCanReadDraft() {
    CalibrationDraft draft = createDraft(1);
    when(drafts.get(eq(courseId), eq(draftId), any())).thenReturn(draft);

    var res = controller.get(courseId, draftId, "req", "trace");
    assertThat(res.draftId()).isEqualTo(draftId);
  }

  @Test
  void readOnlyTeacherIsRejectedBeforeAnyDraftMutationReachesTheService() {
    var readOnly = new CalibrationDraftController(
        drafts, identity, authorizationFor(CourseMembershipFixtures.readOnlyTeacher()));
    var createRequest = new CalibrationDraftController.CreateDraftRequest(null, "{}", null);
    var updateRequest = new CalibrationDraftController.UpdateDraftRequest(1L, "{}", null);
    var resourceRequest = new CalibrationDraftController.ResourceUpdateRequest(1, null);
    MultipartFile skill = new MockMultipartFile(
        "file", "skill.md", "text/markdown", "# skill".getBytes(StandardCharsets.UTF_8));

    assertWriteForbidden(() -> readOnly.create(courseId, createRequest, headers("idemp-key", "req-1", "trace-1")));
    assertWriteForbidden(() -> readOnly.update(courseId, draftId, updateRequest, headers("idemp-key", "req-1", "trace-1")));
    assertWriteForbidden(() -> readOnly.updateResources(courseId, draftId, resourceRequest,
            headers("idemp-key", "req-1", "trace-1")));
    assertWriteForbidden(() -> readOnly.uploadSkill(courseId, draftId, skill, 1L, headers("idemp-key", "req-1", "trace-1")));
    assertWriteForbidden(() -> readOnly.startRun(courseId, draftId, headers(UUID.randomUUID().toString(), "req-1", "trace-1")));

    verifyNoInteractions(drafts);
  }

  private static CalibrationResourceAuthorization authorizationFor(CourseAuthorization courses) {
    return new CalibrationResourceAuthorization(
        courses, mock(CalibrationDraftPort.class), mock(SkillAuthorizationPort.class));
  }
}

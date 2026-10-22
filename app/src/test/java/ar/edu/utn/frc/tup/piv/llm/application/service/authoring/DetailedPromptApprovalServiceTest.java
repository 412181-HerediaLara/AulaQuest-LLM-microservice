package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AuthoringJobStore;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RubricDetailedPromptPort;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.ApprovedDetailedPrompt;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJob;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJobKind;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJobStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.PromptDraftResult;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Aprobar el prompt detallado: solo en borrador y con el origen que decide el servidor. */
class DetailedPromptApprovalServiceTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID VERSION = UUID.randomUUID();
  private static final UUID DRAFT = UUID.randomUUID();
  private static final UUID TEACHER = UUID.randomUUID();
  private static final Instant NOW = Instant.parse("2026-10-21T22:00:00Z");
  private static final CallerIdentity ACTOR = new CallerIdentity("bff", TEACHER, null, null);

  private final ObjectMapper mapper = new ObjectMapper();
  private final RubricDetailedPromptPort prompts = mock(RubricDetailedPromptPort.class);
  private final AuthoringJobStore jobs = mock(AuthoringJobStore.class);
  private final DetailedPromptApprovalService service =
      new DetailedPromptApprovalService(prompts, jobs, mapper, Clock.fixed(NOW, ZoneOffset.UTC));

  private void draftSays(String text) throws Exception {
    String result = mapper.writeValueAsString(new PromptDraftResult(text, List.of(), "prompt-draft-v1", "m"));
    when(jobs.find(COURSE, AuthoringJobKind.PROMPT_DRAFT, DRAFT)).thenReturn(Optional.of(new AuthoringJob(DRAFT,
        new AuthoringJob.Owner(COURSE, TEACHER), AuthoringJobKind.PROMPT_DRAFT, AuthoringJobStatus.COMPLETED, 1,
        new AuthoringJob.Payload(null, result, null))));
  }

  private Optional<ApprovedDetailedPrompt> approve(String text, UUID source) {
    when(prompts.stateOf(COURSE, VERSION)).thenReturn(Optional.of("DRAFT"));
    when(prompts.approve(eq(COURSE), any())).thenReturn(true);
    return service.approve(new DetailedPromptApprovalService.Approval(COURSE, VERSION, text, source), ACTOR);
  }

  @Test
  void theUnchangedGeneratedTextIsMarkedGenerated() throws Exception {
    draftSays("Evaluá así");

    var approved = approve("Evaluá así", DRAFT).orElseThrow();

    assertThat(approved.origin()).isEqualTo(ApprovedDetailedPrompt.GENERATED);
    assertThat(approved.generatorVersion()).isEqualTo("prompt-draft-v1");
    assertThat(approved.approval()).isEqualTo(new ApprovedDetailedPrompt.Approval(TEACHER, NOW));
    verify(prompts).approve(COURSE, approved);
  }

  @Test
  void anEditedOrUnsourcedTextIsMarkedEdited() throws Exception {
    draftSays("Evaluá así");
    assertThat(approve("Evaluá distinto", DRAFT).orElseThrow())
        .extracting(ApprovedDetailedPrompt::origin, ApprovedDetailedPrompt::generatorVersion)
        .containsExactly(ApprovedDetailedPrompt.EDITED, "prompt-draft-v1");

    assertThat(approve("Escrito a mano", null).orElseThrow().generatorVersion()).isNull();

    UUID unknown = UUID.randomUUID();
    assertThat(approve("Otro", unknown).orElseThrow().origin()).isEqualTo(ApprovedDetailedPrompt.EDITED);
  }

  @Test
  void aVersionOfAnotherCourseIsNotFoundAndAPublishedOneIsLocked() {
    when(prompts.stateOf(COURSE, VERSION)).thenReturn(Optional.empty());
    var request = new DetailedPromptApprovalService.Approval(COURSE, VERSION, "x", null);
    assertThat(service.approve(request, ACTOR)).isEmpty();

    when(prompts.stateOf(COURSE, VERSION)).thenReturn(Optional.of("PUBLISHED"));
    assertThatThrownBy(() -> service.approve(request, ACTOR)).isInstanceOf(CodedException.class);
    verify(prompts, never()).approve(any(), any());
  }

  @Test
  void aVersionPublishedMeanwhileOrABlankTextIsRejected() {
    when(prompts.stateOf(COURSE, VERSION)).thenReturn(Optional.of("DRAFT"));
    when(prompts.approve(eq(COURSE), any())).thenReturn(false);
    var request = new DetailedPromptApprovalService.Approval(COURSE, VERSION, "x", null);
    assertThatThrownBy(() -> service.approve(request, ACTOR)).isInstanceOf(CodedException.class);

    var blank = new DetailedPromptApprovalService.Approval(COURSE, VERSION, " ", null);
    assertThatThrownBy(() -> service.approve(blank, ACTOR)).isInstanceOf(CodedException.class);
  }

  @Test
  void aQueuedOrUnreadableDraftDoesNotCountAsGenerated() {
    when(jobs.find(COURSE, AuthoringJobKind.PROMPT_DRAFT, DRAFT)).thenReturn(Optional.of(new AuthoringJob(DRAFT,
        new AuthoringJob.Owner(COURSE, TEACHER), AuthoringJobKind.PROMPT_DRAFT, AuthoringJobStatus.QUEUED, 0,
        new AuthoringJob.Payload("{}", null, null))));
    assertThat(approve("x", DRAFT).orElseThrow().origin()).isEqualTo(ApprovedDetailedPrompt.EDITED);

    when(jobs.find(COURSE, AuthoringJobKind.PROMPT_DRAFT, DRAFT)).thenReturn(Optional.of(new AuthoringJob(DRAFT,
        new AuthoringJob.Owner(COURSE, TEACHER), AuthoringJobKind.PROMPT_DRAFT, AuthoringJobStatus.COMPLETED, 1,
        new AuthoringJob.Payload(null, "{roto", null))));
    assertThatThrownBy(() -> approve("x", DRAFT)).isInstanceOf(IllegalStateException.class);
  }

  @Test
  void findReadsTheApprovedPrompt() {
    var approved = new ApprovedDetailedPrompt(VERSION, "x", ApprovedDetailedPrompt.EDITED, null,
        new ApprovedDetailedPrompt.Approval(null, NOW));
    when(prompts.find(COURSE, VERSION)).thenReturn(Optional.of(approved));

    assertThat(service.find(COURSE, VERSION)).contains(approved);
    assertThatThrownBy(() -> new ApprovedDetailedPrompt(VERSION, "x", "RARO", null, approved.approval()))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new ApprovedDetailedPrompt(VERSION, "x", "EDITED", null, null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new ApprovedDetailedPrompt(VERSION, "x", "EDITED", null,
        new ApprovedDetailedPrompt.Approval(null, null))).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new ApprovedDetailedPrompt(VERSION, null, "EDITED", null, approved.approval()))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new ApprovedDetailedPrompt(VERSION, "x".repeat(12_001), "EDITED", null,
        approved.approval())).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void theSpringConstructorUsesTheSystemClock() {
    var real = new DetailedPromptApprovalService(prompts, jobs, mapper);
    when(prompts.stateOf(COURSE, VERSION)).thenReturn(Optional.of("DRAFT"));
    when(prompts.approve(eq(COURSE), any())).thenReturn(true);

    var approved = real.approve(new DetailedPromptApprovalService.Approval(COURSE, VERSION, "x", null), ACTOR);

    assertThat(approved.orElseThrow().approval().approvedAt()).isNotNull();
  }
}

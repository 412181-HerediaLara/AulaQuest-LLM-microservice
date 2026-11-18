package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentMentionLogPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.MultidomainBudgetGate;
import ar.edu.utn.frc.tup.piv.llm.configuration.MultidomainBudgetSettings.Flow;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.StudentBudgetRejected;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyUse;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static ar.edu.utn.frc.tup.piv.llm.application.service.CodedAssertions.assertCoded;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ProtectedMentionExecutorTest {
  private final UUID student = UUID.randomUUID();
  private final UUID course = UUID.randomUUID();
  private final CallerIdentity actor = new CallerIdentity("chat-service", student, "request", "trace");
  private final AgentMentionLogPort log = mock(AgentMentionLogPort.class);
  private final MultidomainBudgetGate gate = mock(MultidomainBudgetGate.class);
  private final CourseMembershipPort memberships = mock(CourseMembershipPort.class);
  private final ProtectedMentionExecutor executor = new ProtectedMentionExecutor(log, gate, memberships, mock(QuotaRegistry.class));
  private final AgentMentionService.Request request = request("question");

  @BeforeEach
  void fixture() {
    when(memberships.membership(course, student, actor)).thenReturn(new CourseMembershipPort.Membership("STUDENT", "ACTIVE"));
    when(log.find("message")).thenReturn(Optional.empty());
  }

  @Test
  void explicitActivationNeverChargesTeachers() {
    when(gate.enforces(Flow.AGENT_MENTION, course)).thenReturn(true);
    assertTrue(executor.enabled(request));
    assertFalse(executor.enabled(new AgentMentionService.Request("message", course.toString(), "thread", "teacher", student.toString(), "q")));
  }

  @Test
  void declaringTeacherIsNotAnExemptionWithoutCoursesEvidence() {
    when(gate.enforces(Flow.AGENT_MENTION, course)).thenReturn(true);
    var teacher = new AgentMentionService.Request("message", course.toString(), "thread", "teacher", student.toString(), "q");
    assertTrue(executor.controls(teacher));
    assertFalse(executor.enabled(teacher));
    assertCoded(assertThrows(CodedException.class, () -> executor.validateActor(teacher, actor)),
        "LLM_COURSE_NOT_TEACHER", HttpStatus.FORBIDDEN, Map.of("courseId", course.toString()));
    when(memberships.membership(course, student, actor))
        .thenReturn(new CourseMembershipPort.Membership("PROFESSOR", "ACTIVE", true, true));
    executor.validateActor(teacher, actor);
    when(memberships.membership(course, student, actor))
        .thenReturn(new CourseMembershipPort.Membership("PROFESSOR", "INACTIVE", true, true));
    assertCoded(assertThrows(CodedException.class, () -> executor.validateActor(teacher, actor)),
        "LLM_COURSE_NOT_TEACHER", HttpStatus.FORBIDDEN, Map.of("courseId", course.toString()));
    verify(log, never()).find(any());
  }

  @Test
  void fingerprintUsesFullTextAndAuthenticatedService() {
    assertNotEquals(ProtectedMentionExecutor.fingerprint(request("x".repeat(2100)), actor),
        ProtectedMentionExecutor.fingerprint(request("x".repeat(2100) + "tail"), actor));
    assertNotEquals(ProtectedMentionExecutor.fingerprint(request, actor),
        ProtectedMentionExecutor.fingerprint(request, new CallerIdentity("other-service", student, "request", "trace")));
  }

  @Test
  void ambiguousLegacyAndChangedContentNeverReplayOrDispatch() {
    when(log.find("message")).thenReturn(Optional.of(new AgentMentionLogPort.Recorded(course, "answered", "old", List.of(), OffsetDateTime.now())));
    assertThrows(StudentBudgetRejected.class, () -> executor.stored(request, actor));
    when(log.find("message")).thenReturn(Optional.of(row("answered", "different", null)));
    assertThrows(StudentBudgetRejected.class, () -> executor.stored(request, actor));
    verify(log, never()).claimProtected(any(), any());
  }

  @Test
  void replayChecksMembershipAndActorBeforeExposingAnAnswer() {
    assertCoded(assertThrows(CodedException.class,
        () -> executor.stored(request, new CallerIdentity("chat-service", UUID.randomUUID(), "r", "t"))),
        "LLM_DELEGATED_IDENTITY_INVALID", HttpStatus.FORBIDDEN);
    when(memberships.membership(course, student, actor)).thenReturn(new CourseMembershipPort.Membership("STUDENT", "INACTIVE"));
    assertCoded(assertThrows(CodedException.class, () -> executor.stored(request, actor)),
        "LLM_STUDENT_NOT_ACTIVE", HttpStatus.FORBIDDEN,
        Map.of("courseId", course.toString(), "studentId", student.toString()));
    verify(log, never()).find("message");
  }

  @Test
  void aNonUuidStudentOrCohortIsAFieldValidationError() {
    var badStudent = new AgentMentionService.Request("message", course.toString(), "thread", "student", "nope", "q");
    var badCohort = new AgentMentionService.Request("message", "nope", "thread", "student", student.toString(), "q");
    var missingCohort = new AgentMentionService.Request("message", null, "thread", "student", student.toString(), "q");
    assertEquals(List.of(Map.of("field", "student_id", "code", "VALIDATION_INVALID_FORMAT", "params", Map.of())),
        assertCoded(assertThrows(CodedException.class, () -> executor.validateActor(badStudent, actor)),
            "VALIDATION_ERROR", HttpStatus.BAD_REQUEST).errors());
    assertEquals(List.of(Map.of("field", "cohort_id", "code", "VALIDATION_INVALID_FORMAT", "params", Map.of())),
        assertCoded(assertThrows(CodedException.class, () -> executor.validateActor(badCohort, actor)),
            "VALIDATION_ERROR", HttpStatus.BAD_REQUEST).errors());
    assertCoded(assertThrows(CodedException.class, () -> executor.validateActor(missingCohort, actor)),
        "VALIDATION_ERROR", HttpStatus.BAD_REQUEST);
  }

  @Test
  void successfulReplayDoesNotEnterFinancialGate() {
    when(log.find("message")).thenReturn(Optional.of(row("answered", ProtectedMentionExecutor.fingerprint(request, actor), null)));
    assertEquals("original", executor.stored(request, actor).orElseThrow().replyText());
    verify(log, never()).claimProtected(any(), any());
  }

  @Test
  void rejectedReplayKeepsOriginalEconomicCode() {
    when(log.find("message")).thenReturn(Optional.of(row("economic_rejected", ProtectedMentionExecutor.fingerprint(request, actor), "AI_BALANCE_EXHAUSTED")));
    assertEquals(StudentBudgetRejected.Code.AI_BALANCE_EXHAUSTED,
        assertThrows(StudentBudgetRejected.class, () -> executor.stored(request, actor)).code());
  }

  @Test
  void claimOwnerIsRestoredAndAnOldOwnerCannotComplete() {
    when(log.claimProtected(any(), any())).thenReturn(true);
    when(log.recordProtected(any(), any())).thenReturn(true);
    when(gate.invoke(any(), any(), any(), any())).thenAnswer(call -> {
      Supplier<?> body = call.getArgument(3);
      return body.get();
    });
    var response = executor.execute(entry(), request, actor, Duration.ofSeconds(2), () -> {
      assertTrue(executor.record(entry()));
      return Optional.of(new AgentMentionService.Response("new", List.of(), "OK"));
    });
    assertEquals("new", response.orElseThrow().replyText());
    assertFalse(executor.record(entry()));
    when(log.recordProtected(any(), any())).thenReturn(false);
    assertThrows(StudentBudgetRejected.class, () -> executor.execute(entry(), request, actor,
        Duration.ofSeconds(2), () -> { executor.record(entry()); return Optional.empty(); }));
  }

  @Test
  void financialFailureIsPersistedButUnexpectedFailureReleasesOnlyOwnClaim() {
    when(log.claimProtected(any(), any())).thenReturn(true);
    when(log.recordProtected(any(), any())).thenReturn(true);
    when(gate.invoke(any(), any(), any(), any()))
        .thenThrow(new StudentBudgetRejected(StudentBudgetRejected.Code.AI_BALANCE_EXHAUSTED, null));
    assertThrows(StudentBudgetRejected.class, () -> executor.execute(entry(), request, actor, Duration.ofSeconds(2), Optional::empty));
    verify(log).recordProtected(any(), any());
    verify(log, never()).releaseProtected(any(), any());
    doThrow(new IllegalStateException("synthetic")).when(gate).invoke(any(), any(), any(), any());
    assertThrows(IllegalStateException.class, () -> executor.execute(entry(), request, actor, Duration.ofSeconds(2), Optional::empty));
    verify(log).releaseProtected(any(), any());
  }

  // D7: el @agente tiene su propia key; si la generación saldrá con ella no se cotiza contra el saldo del alumno.
  @Test
  void theGenerationStageIsQuotedOnlyWhenNoTeacherKeyServesTheAgent() {
    when(log.claimProtected(any(), any())).thenReturn(true);
    when(gate.invoke(any(), any(), any(), any())).thenReturn(Optional.empty());
    var captured = org.mockito.ArgumentCaptor.forClass(MultidomainBudgetGate.Plan.class);
    var personalKeys = mock(ar.edu.utn.frc.tup.piv.llm.application.service.PersonalKeyRouting.class);

    executor.execute(entry(), request, actor, Duration.ofSeconds(2), Optional::empty);
    verify(gate).invoke(any(), any(), captured.capture(), any());
    assertEquals(List.of(ModelFunction.EMBEDDING, ModelFunction.AGENT), captured.getValue().stages());

    executor.setPersonalKeys(personalKeys);
    executor.execute(entry(), request, actor, Duration.ofSeconds(2), Optional::empty);
    org.mockito.Mockito.verify(gate, org.mockito.Mockito.times(2)).invoke(any(), any(), captured.capture(), any());
    assertEquals(List.of(ModelFunction.EMBEDDING, ModelFunction.AGENT), captured.getValue().stages());

    when(personalKeys.resolve(org.mockito.ArgumentMatchers.eq(PersonalKeyUse.AGENT), any())).thenReturn(Optional.of(
        new ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort.ModelCandidate(0,
            new ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary(UUID.randomUUID(), "fake", "m", "1",
                "ENABLED"), UUID.randomUUID())));
    executor.execute(entry(), request, actor, Duration.ofSeconds(2), Optional::empty);
    org.mockito.Mockito.verify(gate, org.mockito.Mockito.times(3)).invoke(any(), any(), captured.capture(), any());
    assertEquals(List.of(ModelFunction.EMBEDDING), captured.getValue().stages());
  }

  private AgentMentionService.Request request(String text) {
    return new AgentMentionService.Request("message", course.toString(), "thread", "student", student.toString(), text);
  }

  private AgentMentionLogPort.Recorded row(String outcome, String hash, String error) {
    return new AgentMentionLogPort.Recorded(course, outcome, "original", List.of(), OffsetDateTime.now(),
        new AgentMentionLogPort.FinancialIdentity(student, hash, error));
  }

  private AgentMentionLogPort.Entry entry() {
    return new AgentMentionLogPort.Entry(new AgentMentionLogPort.Mention("message", course, "thread", "student", student, "question"),
        "answered", "new", List.of(), "request", "trace");
  }
}

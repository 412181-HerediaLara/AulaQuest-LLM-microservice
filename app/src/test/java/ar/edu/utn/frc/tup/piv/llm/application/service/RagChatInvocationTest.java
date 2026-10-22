package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagChatAuditPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.VerificationIdempotencyPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.StudentBudgetRejected;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.Conversation;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.ConversationRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static ar.edu.utn.frc.tup.piv.llm.application.service.CodedAssertions.assertCoded;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class RagChatInvocationTest {
  private final UUID course = UUID.randomUUID();
  private final UUID student = UUID.randomUUID();
  private final UUID key = UUID.randomUUID();
  private final CallerIdentity actor = new CallerIdentity("practice-service", student, "request", "trace");
  private final RagEconomicGate finance = mock(RagEconomicGate.class);
  private final VerificationIdempotencyPort idempotency = mock(VerificationIdempotencyPort.class);
  private final ConversationRepository conversations = mock(ConversationRepository.class);
  private final ObjectMapper mapper = new ObjectMapper();
  private final RagChatInvocation invocation = new RagChatInvocation(new RagChatService.Bookkeeping(
      mock(RagChatAuditPort.class), idempotency, mapper, new RagMetrics(), finance), conversations);

  @Test
  void storedEconomicFailureReplaysItsCodeWithoutCallingTheProvider() {
    var request = request(null);
    when(finance.enabled(course)).thenReturn(true);
    when(idempotency.replay(eq("rag.chat"), eq(actor), eq(key), any()))
        .thenReturn(Optional.of(mapper.createObjectNode().put("_economic_error", "AI_BALANCE_EXHAUSTED")));
    var failure = assertThrows(StudentBudgetRejected.class,
        () -> invocation.respond(request, key, actor, true, hash -> { throw new AssertionError("No replay dispatch"); }));
    assertEquals(StudentBudgetRejected.Code.AI_BALANCE_EXHAUSTED, failure.code());
    verify(finance).validate(request, actor);
    verify(idempotency, never()).complete(any(), any(), any(), any(), any());
  }

  @Test
  void aRejectedOperationStoresOnlyItsSafeCodeAndUnexpectedFailureDoesNotStoreSuccess() {
    var request = request(null);
    var rejected = new StudentBudgetRejected(StudentBudgetRejected.Code.AI_PRICING_UNAVAILABLE, null);
    assertSame(rejected, assertThrows(StudentBudgetRejected.class,
        () -> invocation.respond(request, key, actor, true, hash -> { throw rejected; })));
    verify(idempotency).complete(eq("rag.chat"), eq(actor), eq(key), any(),
        eq(mapper.createObjectNode().put("_economic_error", "AI_PRICING_UNAVAILABLE")));
    UUID otherKey = UUID.randomUUID();
    assertThrows(IllegalStateException.class,
        () -> invocation.respond(request, otherKey, actor, true, hash -> { throw new IllegalStateException("synthetic"); }));
    verify(idempotency, never()).complete(eq("rag.chat"), eq(actor), eq(otherKey), any(), any());
  }

  @Test
  void missingOrForeignCohortConversationIsRejectedBeforeReadingTheIdempotencyStore() {
    when(finance.enabled(course)).thenReturn(true);
    UUID missing = UUID.randomUUID();
    assertCoded(assertThrows(CodedException.class,
        () -> invocation.respond(request(missing), key, actor, true, hash -> null)),
        "LLM_CONVERSATION_NOT_FOUND", HttpStatus.NOT_FOUND, Map.of("conversationId", missing.toString()));
    var foreign = Conversation.nueva(UUID.randomUUID(), student, null, "synthetic");
    when(conversations.findById(foreign.id())).thenReturn(Optional.of(foreign));
    assertCoded(assertThrows(CodedException.class,
        () -> invocation.respond(request(foreign.id()), key, actor, true, hash -> null)),
        "LLM_CONVERSATION_COURSE_MISMATCH", HttpStatus.FORBIDDEN, Map.of("courseId", course.toString()));
    verifyNoInteractions(idempotency);
  }

  @Test
  void failedMembershipStopsBeforeConversationOrReplayAndOwnConversationKeepsTheResponse() {
    when(finance.enabled(course)).thenReturn(true);
    var request = request(null);
    doThrow(new IllegalStateException("Courses unavailable")).when(finance).validate(request, actor);
    assertThrows(IllegalStateException.class, () -> invocation.respond(request, key, actor, true, hash -> null));
    verifyNoInteractions(conversations, idempotency);
    var own = Conversation.nueva(course, student, null, "synthetic");
    when(conversations.findById(own.id())).thenReturn(Optional.of(own));
    var response = new RagChatService.Response(new RagChatService.Answer("synthetic", "OK", ""),
        new RagChatService.Usage(1, false, "TUTOR"), new RagChatService.Sources(List.of(), own.id()));
    assertSame(response, invocation.respond(request(own.id()), key, actor, true, hash -> response));
    verify(idempotency).complete(eq("rag.chat"), eq(actor), eq(key), any(), eq(mapper.valueToTree(response)));
  }

  @Test
  void withoutEconomicGateAForeignConversationIsStillRejectedAndNoGateCallIsMade() {
    var foreign = Conversation.nueva(course, UUID.randomUUID(), null, "synthetic");
    when(conversations.findById(foreign.id())).thenReturn(Optional.of(foreign));
    assertCoded(assertThrows(CodedException.class,
        () -> invocation.respond(request(foreign.id()), key, actor, false, hash -> null)),
        "LLM_CONVERSATION_COURSE_MISMATCH", HttpStatus.FORBIDDEN, Map.of("courseId", course.toString()));
    verifyNoInteractions(idempotency, finance);
  }

  @Test
  void withoutEconomicGateOwnOrAbsentConversationAnswersWithoutAdmission() {
    var own = Conversation.nueva(course, student, null, "synthetic");
    when(conversations.findById(own.id())).thenReturn(Optional.of(own));
    var response = new RagChatService.Response(new RagChatService.Answer("synthetic", "OK", ""),
        new RagChatService.Usage(0, false, "TUTOR"), new RagChatService.Sources(List.of(), own.id()));
    assertSame(response, invocation.respond(request(own.id()), key, actor, false, hash -> response));
    assertSame(response, invocation.respond(request(null), UUID.randomUUID(), actor, false, hash -> response));
    assertSame(response, invocation.respond(request(UUID.randomUUID()), UUID.randomUUID(), actor, false, hash -> response));
    verify(finance, never()).validate(any(), any());
  }

  private RagChatService.Request request(UUID conversation) {
    return new RagChatService.Request(course, student, List.of(UUID.randomUUID()), "synthetic question", conversation);
  }
}

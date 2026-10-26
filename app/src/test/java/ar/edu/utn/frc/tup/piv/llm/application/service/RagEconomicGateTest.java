package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagChatAuditPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagChatDocumentQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.VerificationIdempotencyPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.MultidomainBudgetGate;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.VectorStorePort;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.Conversation;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.ConversationRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.MessageRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import static ar.edu.utn.frc.tup.piv.llm.application.service.CodedAssertions.assertCoded;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class RagEconomicGateTest {
  private final UUID course = UUID.randomUUID();
  private final UUID student = UUID.randomUUID();
  private final CallerIdentity actor = new CallerIdentity("practice-service", student, "request", "trace");
  private final CourseMembershipPort memberships = mock(CourseMembershipPort.class);
  private final RagEconomicGate gate = new RagEconomicGate(mock(MultidomainBudgetGate.class), memberships);

  @Test
  void economicIdentityCannotComeFromAHumanWorkbenchOrADifferentStudent() {
    var request = request(null);
    assertCoded(assertThrows(CodedException.class,
        () -> gate.validate(request, CallerIdentity.ofUser(student, "request", "trace"))),
        "LLM_DELEGATED_IDENTITY_INVALID", HttpStatus.FORBIDDEN);
    assertCoded(assertThrows(CodedException.class,
        () -> gate.validate(request, new CallerIdentity("workbench", student, "request", "trace"))),
        "LLM_DELEGATED_IDENTITY_INVALID", HttpStatus.FORBIDDEN);
    assertCoded(assertThrows(CodedException.class, () -> gate.validate(request,
        new CallerIdentity("practice-service", UUID.randomUUID(), "request", "trace"))),
        "LLM_DELEGATED_IDENTITY_INVALID", HttpStatus.FORBIDDEN);
    verifyNoInteractions(memberships);
  }

  @Test
  void membershipIsRequiredEvenWhenTheServiceAlreadyAuthenticatedTheStudent() {
    when(memberships.membership(course, student, actor)).thenReturn(new CourseMembershipPort.Membership("STUDENT", "INACTIVE"));
    assertCoded(assertThrows(CodedException.class, () -> gate.validate(request(null), actor)),
        "LLM_STUDENT_NOT_ACTIVE", HttpStatus.FORBIDDEN,
        Map.of("courseId", course.toString(), "studentId", student.toString()));
    when(memberships.membership(course, student, actor)).thenReturn(new CourseMembershipPort.Membership("STUDENT", "ACTIVE"));
    gate.validate(request(null), actor);
  }

  @Test
  void anotherStudentConversationIsRejectedBeforeReplayCacheHistoryOrEmbedding() {
    var finance = mock(RagEconomicGate.class);
    var conversations = mock(ConversationRepository.class);
    var messages = mock(MessageRepository.class);
    var embeddings = mock(EmbeddingInvocationService.class);
    var idempotency = mock(VerificationIdempotencyPort.class);
    var guardrail = mock(RagQueryGuardrail.class);
    when(finance.enabled(course)).thenReturn(true);
    var foreign = Conversation.nueva(course, UUID.randomUUID(), null, "synthetic");
    when(conversations.findById(foreign.id())).thenReturn(Optional.of(foreign));
    var service = new RagChatService(mock(ModelInvocationService.class),
        new RagChatService.RagRetrieval(embeddings, mock(VectorStorePort.class), mock(RagChatDocumentQueryPort.class),
            mock(SupportPolicyPort.class)), new TutorInteractionService.ConversationStore(conversations, messages), guardrail,
        new RagChatService.Bookkeeping(mock(RagChatAuditPort.class), idempotency, new ObjectMapper(), new RagMetrics(), finance),
        new RagChatService.Timeouts(1000, 1000));
    assertCoded(assertThrows(CodedException.class,
        () -> service.responder(request(foreign.id()), UUID.randomUUID(), actor)),
        "LLM_CONVERSATION_COURSE_MISMATCH", HttpStatus.FORBIDDEN, Map.of("courseId", course.toString()));
    verifyNoInteractions(idempotency, guardrail, messages, embeddings);
  }

  private RagChatService.Request request(UUID conversation) {
    return new RagChatService.Request(course, student, List.of(UUID.randomUUID()), "synthetic question", conversation);
  }
}

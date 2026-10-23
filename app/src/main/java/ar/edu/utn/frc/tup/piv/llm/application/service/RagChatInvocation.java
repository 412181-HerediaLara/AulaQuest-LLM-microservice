package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.ProviderCostScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.StudentBudgetRejected;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.ConversationRepository;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;

/** Identidad, replay y admisión del chat separados de su respuesta pedagógica. */
final class RagChatInvocation {
  /** Namespace funcional histórico. */
  private static final String OPERATION = "rag.chat";
  /** Persistencia y métricas vigentes. */
  private final RagChatService.Bookkeeping bookkeeping;
  /** Propiedad de la conversación antes de acceder al replay o al historial. */
  private final ConversationRepository conversations;

  RagChatInvocation(RagChatService.Bookkeeping bookkeepingParam, ConversationRepository conversationsParam) {
    bookkeeping = bookkeepingParam;
    conversations = conversationsParam;
  }

  boolean enabled(RagChatService.Request request) {
    return bookkeeping.finance() != null && bookkeeping.finance().enabled(request.courseCohortId());
  }

  RagChatService.Response respond(RagChatService.Request request, UUID key, CallerIdentity actor,
      boolean economicGate, Function<String, RagChatService.Response> body) {
    long start = System.nanoTime();
    boolean protectedCall = economicGate && protectedCall(request, actor);
    if (protectedCall) {
      bookkeeping.finance().validate(request, actor);
    }
    validateOwner(request, protectedCall);
    String hash = RagChatSupport.hash(request);
    var replay = bookkeeping.idempotency().replay(OPERATION, actor, key, hash);
    if (replay.isPresent()) {
      var error = replay.get().get("_economic_error");
      if (error != null) {
        throw new StudentBudgetRejected(StudentBudgetRejected.Code.valueOf(error.asText()), null);
      }
      return RagChatSupport.parse(bookkeeping.mapper(), replay.get());
    }
    try {
      var response = body.apply(hash);
      bookkeeping.idempotency().complete(OPERATION, actor, key, UUID.randomUUID(), bookkeeping.mapper().valueToTree(response));
      String outcome = "OK".equals(response.estado()) ? "answered"
          : ("UNAVAILABLE".equals(response.estado()) ? "error" : "abstained");
      recordDuration(start, outcome);
      return response;
    } catch (StudentBudgetRejected rejected) {
      bookkeeping.idempotency().complete(OPERATION, actor, key, UUID.randomUUID(),
          bookkeeping.mapper().createObjectNode().put("_economic_error", rejected.code().name()));
      recordDuration(start, "error");
      throw rejected;
    } catch (RuntimeException failure) {
      recordDuration(start, "error");
      throw failure;
    }
  }

  RagChatService.Response invoke(RagEconomicGate.Call call, Supplier<RagChatService.Response> body) {
    return protectedCall(call.request(), call.actor()) ? bookkeeping.finance().invoke(call, body) : body.get();
  }

  private boolean protectedCall(RagChatService.Request request, CallerIdentity actor) {
    return enabled(request) && !bookkeeping.finance().institutional(request.courseCohortId(), actor);
  }

  static AiCallAttribution attribution(UUID course) {
    var current = AiCallScope.current();
    return new AiCallAttribution(AiCallDomain.RAG, course,
        ProviderCostScope.current() != null && course.equals(current.courseCohortId()) ? current.userId() : null);
  }

  private void recordDuration(long start, String outcome) {
    bookkeeping.metrics().recordQueryDuration(Duration.ofNanos(System.nanoTime() - start), outcome);
  }

  private void validateOwner(RagChatService.Request request, boolean mustExist) {
    if (request.conversacionId() == null) {
      return;
    }
    var found = conversations.findById(request.conversacionId());
    if (found.isEmpty() && !mustExist) {
      return;
    }
    var conversation = found.orElseThrow(() -> new CodedException(
        CatalogCodes.LLM_CONVERSATION_NOT_FOUND,
        "Conversación no encontrada",
        Map.of("conversationId", request.conversacionId().toString())));
    if (!request.courseCohortId().equals(conversation.courseCohortId())
        || !Objects.equals(request.learnerId(), conversation.learnerId())) {
      throw new CodedException(
          CatalogCodes.LLM_CONVERSATION_COURSE_MISMATCH,
          "La conversación no pertenece al alumno y cohorte",
          Map.of("courseId", request.courseCohortId().toString()));
    }
  }
}

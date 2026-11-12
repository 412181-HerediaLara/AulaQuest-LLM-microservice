package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.CachedTokensScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AssistantConversation;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelResponseSchema;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ChatMessage;
import java.util.stream.Collectors;

/** What the model gateway does for a request sent by native roles: the
 * system text, the input estimate over the whole conversation, the usage
 * of the call and the check of an answer that only asks for tools. */
final class ConversationInvocations {
  private ConversationInvocations() { }

  /** @param conversation messages with roles
   * @return the system messages joined, the logical system prompt */
  static String systemText(AssistantConversation conversation) {
    return conversation.messages().stream()
        .filter(message -> message.role() == ChatMessage.Role.SYSTEM)
        .map(ChatMessage::text).collect(Collectors.joining("\n\n"));
  }

  /** @param system system prompt
   * @param user user prompt
   * @param conversation conversation sent by roles, or {@code null}
   * @return estimated input tokens of what reaches the provider */
  static int estimatedInput(String system, String user, AssistantConversation conversation) {
    if (conversation == null) {
      return GatewayUsageLog.estimateTokens(system) + GatewayUsageLog.estimateTokens(user);
    }
    return GatewayUsageLog.estimateTokens(conversation.allText());
  }

  // Tokens for the usage record. It runs on the thread that records the call
  // (the call itself runs on a worker), so the cache hit is handed over here.
  static int[] usageOf(ModelInvocationResult result, int estimatedIn) {
    CachedTokensScope.set(result.completion().cachedTokens());
    return new int[] {result.inputTokens() != null ? result.inputTokens() : estimatedIn,
        result.outputTokens() != null ? result.outputTokens() : GatewayUsageLog.estimateTokens(result.text())};
  }

  // A step that only asks for tools has no text: valid when it carries calls.
  static void validateTutorResult(ModelResponseSchema schema, ModelInvocationResult result) {
    if (result.toolCalls().isEmpty()) {
      schema.validate(ModelFunction.TUTOR, result.text());
    }
  }
}

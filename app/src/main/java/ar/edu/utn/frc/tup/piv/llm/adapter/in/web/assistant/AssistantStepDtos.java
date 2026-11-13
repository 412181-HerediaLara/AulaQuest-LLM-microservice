package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.assistant;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.service.assistant.AssistantStepService;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.SkippedKey;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.Assistance;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CodeFragments;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ChatMessage;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ToolCall;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ToolDefinition;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** Wire shapes of {@code /assistant/steps}. Every key is snake_case. */
interface AssistantStepDtos {

  /** Request body.
   * @param assistance SOCRATIC_TUTOR, ASSISTED or AGENT
   * @param messages conversation with roles
   * @param tools tools already filtered by the caller
   * @param expectedSolution reference solution for leak detection only
   * @param attemptContext attempt data */
  record StepRequest(
      @JsonProperty("assistance") String assistance,
      @JsonProperty("messages") List<Message> messages,
      @JsonProperty("tools") List<Tool> tools,
      @JsonProperty("expected_solution") String expectedSolution,
      @JsonProperty("attempt_context") Context attemptContext) {

    /** Converts the body to the service command, failing closed on unknown values.
     * @param key Idempotency-Key header
     * @param language response language of fixed notices
     * @return the command */
    AssistantStepService.Command toCommand(UUID key, String language) {
      Assistance level = Assistance.parse(assistance).orElseThrow(() -> CatalogCodes.unprocessable(
          "assistance debe ser SOCRATIC_TUTOR, ASSISTED o AGENT", "assistance", CatalogCodes.VALIDATION_INVALID_VALUE,
          Map.of("allowed", List.of(Assistance.values()).stream().map(Enum::name).toList())));
      List<ChatMessage> converted = new ArrayList<>();
      for (Message message : messages == null ? List.<Message>of() : messages) {
        converted.add(message.toChat());
      }
      List<ToolDefinition> declared = new ArrayList<>();
      for (Tool tool : tools == null ? List.<Tool>of() : tools) {
        declared.add(new ToolDefinition(tool.name(), tool.description(),
            tool.parameters() == null ? null : tool.parameters().toString()));
      }
      var context = attemptContext == null ? new Context(null, null, null, null, null, null, null, null) : attemptContext;
      return new AssistantStepService.Command(key, level, converted, declared, expectedSolution,
          new AssistantStepService.AttemptContext(context.attemptId(), context.studentId(), context.courseId(),
              context.attemptMode(), context.language(), context.turnId(), keyMode(context.studentKeyMode()), tokenCap(context.tokenCap())),
          language);
    }

    // Absent means no cap; a cap below 1 is not a cap.
    private static Long tokenCap(Long requested) {
      if (requested != null && requested < 1) {
        throw CatalogCodes.unprocessable("token_cap debe ser >= 1", "attempt_context.token_cap",
            CatalogCodes.VALIDATION_INVALID_VALUE, Map.of());
      }
      return requested;
    }

    // Unknown or absent values fail closed to the system key.
    private static String keyMode(String requested) {
      return "STUDENT_THEN_SYSTEM".equals(requested) || "STUDENT_ONLY".equals(requested)
          ? requested : "SYSTEM_ONLY";
    }

    @Override
    public String toString() {
      return "StepRequest[assistance=" + assistance + ", expectedSolution="
          + (expectedSolution == null ? "null" : "[REDACTED]") + "]";
    }
  }

  /** One message.
   * @param role system, user, assistant or tool
   * @param content text
   * @param toolCalls tool calls of an assistant message
   * @param toolCallId call a tool message answers
   * @param error whether the tool result is an error */
  record Message(
      @JsonProperty("role") String role,
      @JsonProperty("content") String content,
      @JsonProperty("tool_calls") List<Call> toolCalls,
      @JsonProperty("tool_call_id") String toolCallId,
      @JsonProperty("error") Boolean error) {

    ChatMessage toChat() {
      String normalized = role == null ? "" : role.toLowerCase(Locale.ROOT);
      String text = content == null ? "" : content;
      return switch (normalized) {
        case "system" -> ChatMessage.system(text);
        case "user" -> ChatMessage.user(text);
        case "assistant" -> toolCalls == null || toolCalls.isEmpty()
            ? ChatMessage.assistant(text)
            : ChatMessage.assistantToolUse(text, toolCalls.stream().map(Call::toSpi).toList());
        case "tool" -> ChatMessage.toolResult(toolCallId, text, Boolean.TRUE.equals(error));
        default -> throw CatalogCodes.unprocessable("role debe ser system, user, assistant o tool", "messages.role",
            CatalogCodes.VALIDATION_INVALID_VALUE, Map.of("allowed", List.of("system", "user", "assistant", "tool")));
      };
    }
  }

  /** A tool call inside a message or an answer.
   * @param id call id
   * @param name tool name
   * @param arguments arguments as a JSON string */
  record Call(
      @JsonProperty("id") String id,
      @JsonProperty("name") String name,
      @JsonProperty("arguments") String arguments) {
    ToolCall toSpi() {
      return new ToolCall(id, name, arguments);
    }

    static Call of(ToolCall call) {
      return new Call(call.id(), call.name(), call.argumentsJson());
    }
  }

  /** A tool the model may ask for.
   * @param name tool name
   * @param description what it does
   * @param parameters JSON Schema of the arguments */
  record Tool(
      @JsonProperty("name") String name,
      @JsonProperty("description") String description,
      @JsonProperty("parameters") JsonNode parameters) { }

  // Attempt context.
  // - attemptId: attempt
  // - studentId: student
  // - courseId: course cohort
  // - attemptMode: PRACTICE or ASSESSMENT
  // - language: programming language of the challenge
  // - turnId: turn of the assistant the step belongs to (up to 128 characters)
  // - studentKeyMode: mode the practice froze; unknown or absent counts as
  //   SYSTEM_ONLY
  // - tokenCap: token cap of the level in this attempt; absent or null means
  //   no cap
  record Context(
      @JsonProperty("attempt_id") UUID attemptId,
      @JsonProperty("student_id") UUID studentId,
      @JsonProperty("course_id") UUID courseId,
      @JsonProperty("attempt_mode") String attemptMode,
      @JsonProperty("language") String language,
      @JsonProperty("turn_id") String turnId,
      @JsonProperty("student_key_mode") String studentKeyMode,
      @JsonProperty("token_cap") Long tokenCap) { }

  // Response body: step id, text for the student, fingerprints of the code
  // blocks, tools to run, label of the request, why the step ended, usage,
  // when a model answered, its provider, model and the scope of the key
  // (SYSTEM, COURSE or STUDENT), and what the output filter did (NONE,
  // TRIMMED or SOLUTION_HIDDEN).
  record StepResponse(
      @JsonProperty("step_id") String stepId,
      @JsonProperty("content") String content,
      @JsonProperty("code_fragments") List<Fragment> codeFragments,
      @JsonProperty("tool_calls") List<Call> toolCalls,
      @JsonProperty("intent_label") String intentLabel,
      @JsonProperty("finish_reason") String finishReason,
      @JsonProperty("usage") UsageBody usage,
      @JsonProperty("provider") String provider,
      @JsonProperty("model") String model,
      @JsonProperty("credential_scope") String credentialScope,
      @JsonProperty("guard_action") String guardAction,
      @JsonProperty("skipped_keys") @JsonInclude(JsonInclude.Include.NON_EMPTY) List<SkippedKeyBody> skippedKeys) {

    static StepResponse from(AssistantStepService.Result result) {
      var usage = result.usage();
      return new StepResponse(result.stepId(), result.content(),
          result.codeFragments().stream().map(Fragment::of).toList(),
          result.toolCalls().stream().map(Call::of).toList(), result.intentLabel(), result.finishReason(),
          new UsageBody(usage.promptTokens(), usage.completionTokens(), usage.latencyMs(), usage.provider(),
              usage.model(), usage.classifierPromptTokens(), usage.classifierCompletionTokens()),
          usage.provider(), usage.model(), usage.credentialScope(), result.guardAction().name(),
          result.skippedKeys().stream().map(SkippedKeyBody::of).toList());
    }
  }

  // A key of the student the turn skipped. Never carries the key or its mask.
  // - provider: public provider name
  // - reason: closed reason: provider_not_admitted, no_model_for_function,
  //   suspended, failing or quota_cooldown
  record SkippedKeyBody(
      @JsonProperty("provider") String provider,
      @JsonProperty("reason") String reason) {
    static SkippedKeyBody of(SkippedKey key) {
      return new SkippedKeyBody(key.provider(), key.reason());
    }
  }

  /** A returned code block.
   * @param language language tag
   * @param lines non-blank lines
   * @param fingerprint hash of the block
   * @param normalizedFingerprint hash without comments or whitespace differences */
  record Fragment(
      @JsonProperty("language") String language,
      @JsonProperty("lines") int lines,
      @JsonProperty("fingerprint") String fingerprint,
      @JsonProperty("normalized_fingerprint") String normalizedFingerprint) {
    static Fragment of(CodeFragments.Fragment fragment) {
      return new Fragment(fragment.language(), fragment.lines(), fragment.fingerprint(),
          fragment.normalizedFingerprint());
    }
  }

  // Usage of a step.
  // - promptTokens: input tokens
  // - completionTokens: output tokens
  // - latencyMs: elapsed time
  // - provider: provider key
  // - model: model id
  // - classifierPromptTokens: input tokens of the intent classifier
  // - classifierCompletionTokens: output tokens of the intent classifier
  record UsageBody(
      @JsonProperty("prompt_tokens") int promptTokens,
      @JsonProperty("completion_tokens") int completionTokens,
      @JsonProperty("latency_ms") long latencyMs,
      @JsonProperty("provider") String provider,
      @JsonProperty("model") String model,
      @JsonProperty("classifier_prompt_tokens") int classifierPromptTokens,
      @JsonProperty("classifier_completion_tokens") int classifierCompletionTokens) { }
}

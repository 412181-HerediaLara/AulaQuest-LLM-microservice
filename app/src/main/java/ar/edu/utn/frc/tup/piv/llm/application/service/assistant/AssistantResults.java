package ar.edu.utn.frc.tup.piv.llm.application.service.assistant;

import ar.edu.utn.frc.tup.piv.llm.application.service.TutorIntentClassifier;
import ar.edu.utn.frc.tup.piv.llm.application.service.assistant.AssistantStepService.Command;
import ar.edu.utn.frc.tup.piv.llm.application.service.assistant.AssistantStepService.Result;
import ar.edu.utn.frc.tup.piv.llm.application.service.assistant.AssistantStepService.Usage;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.SkippedKey;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AssistanceGuard;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CodeFragments;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.GuardAction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ToolCall;
import java.util.List;

/** The answers a step can end with: what the model said, what a cancelled
 * step had already handed over, a refusal and a failure. */
final class AssistantResults {
  /** Nanoseconds in a millisecond. */
  private static final long NANOS_PER_MILLI = 1_000_000L;
  /** Risk level the levels with code are reviewed at. */
  private static final String REVIEW_RISK = "medium";

  private AssistantResults() { }

  /** @param stepId public step id
   * @param label intent label
   * @param model what the model answered
   * @param delivered text and tool calls the student gets
   * @param started {@link System#nanoTime()} at the start
   * @return the answer of the step */
  static Result answered(String stepId, String label, ModelInvocationResult model, Delivered delivered,
      long started) {
    String finish = delivered.leaked()
        ? AssistantStepService.FINISH_CONTENT_FILTER : finishReason(model, delivered.calls());
    return new Result(stepId, delivered.content(), CodeFragments.of(delivered.content()),
        delivered.calls(), label, finish, usage(model, started), delivered.guardAction(),
        List.of());
  }

  static Result withClassifier(Result result, TutorIntentClassifier.Classification classification) {
    Usage u = result.usage();
    Usage usage = new Usage(u.promptTokens(), u.completionTokens(), u.latencyMs(), u.provider(), u.model(),
        u.cachedTokens(), u.credentialScope(), classification.promptTokens(), classification.completionTokens());
    return new Result(result.stepId(), result.content(), result.codeFragments(), result.toolCalls(),
        result.intentLabel(), result.finishReason(), usage, result.guardAction(), result.skippedKeys());
  }

  /** @param result an answer
   * @param skipped keys of the student skipped when the turn chose its credential
   * @return the same answer reporting them */
  static Result withSkipped(Result result, List<SkippedKey> skipped) {
    return new Result(result.stepId(), result.content(), result.codeFragments(), result.toolCalls(),
        result.intentLabel(), result.finishReason(), result.usage(), result.guardAction(), skipped);
  }

  /** What reached the student.
   * @param content text after the output filter
   * @param calls tool calls the caller may run
   * @param leaked whether the stream stopped for revealing the solution
   * @param guardAction lo que hizo el filtro de salida con la respuesta */
  record Delivered(String content, List<ToolCall> calls, boolean leaked, GuardAction guardAction) { }

  // What a cancelled step had already handed over: the streamed text, its
  // code fingerprints, the tool calls sent and the usage known so far.
  static Result partial(String stepId, String label, AssistantStreamSession session,
      ModelInvocationResult model, long started) {
    String content = session == null ? "" : session.emitted();
    List<ToolCall> calls = session == null ? List.of() : session.sentCalls();
    Usage usage;
    if (model != null) {
      usage = usage(model, started);
    } else if (session != null && session.usage() != null) {
      var reported = session.usage();
      usage = new Usage(orZero(reported.inputTokens()), orZero(reported.outputTokens()), elapsed(started),
          null, null, reported.cacheReadTokens());
    } else {
      usage = new Usage(0, 0, elapsed(started), null, null);
    }
    return new Result(stepId, content, CodeFragments.of(content), calls, label,
        AssistantStepService.FINISH_CANCELLED, usage, session == null ? GuardAction.NONE : session.guardAction(),
        List.of());
  }

  /** @param result answer of a step
   * @return whether the student got any text or tool call */
  static boolean delivered(Result result) {
    return !result.content().isEmpty() || !result.toolCalls().isEmpty();
  }

  /** @param stepId public step id, may be {@code null}
   * @param notice fixed text for the student
   * @param label intent label
   * @return an answer that did not call the model */
  static Result refused(String stepId, String notice, String label) {
    return new Result(stepId, notice, List.of(), List.of(), label, AssistantStepService.FINISH_STOP,
        new Usage(0, 0, 0L, null, null), GuardAction.NONE, List.of());
  }

  /** @param stepId public step id
   * @param label intent label
   * @return what the registry keeps of a failed step */
  static Result failed(String stepId, String label) {
    return new Result(stepId, "", List.of(), List.of(), label, AssistantStepService.FINISH_ERROR,
        new Usage(0, 0, 0L, null, null), GuardAction.NONE, List.of());
  }

  /** @param result an answer
   * @param stepId public step id
   * @return the same answer with that id */
  static Result withId(Result result, String stepId) {
    return new Result(stepId, result.content(), result.codeFragments(), result.toolCalls(),
        result.intentLabel(), result.finishReason(), result.usage(), result.guardAction(), result.skippedKeys());
  }

  /** @param command request
   * @return what the output filter reviews the answer against */
  static AssistanceGuard.Review review(Command command) {
    return new AssistanceGuard.Review(command.assistance(), 1, command.expectedSolution(), REVIEW_RISK,
        AssistantRequests.lastUserText(command.messages()), command.responseLanguage());
  }

  private static Usage usage(ModelInvocationResult model, long started) {
    return new Usage(orZero(model.inputTokens()), orZero(model.outputTokens()), elapsed(started),
        model.provider(), model.model(), model.completion().cachedTokens(), model.credentialScope());
  }

  private static String finishReason(ModelInvocationResult model, List<ToolCall> calls) {
    if (!calls.isEmpty()) {
      return AssistantStepService.FINISH_TOOL_CALLS;
    }
    var finish = model.completion().finish();
    if (finish == null) {
      return AssistantStepService.FINISH_STOP;
    }
    return switch (finish) {
      case LENGTH -> AssistantStepService.FINISH_LENGTH;
      case CONTENT_FILTER -> AssistantStepService.FINISH_CONTENT_FILTER;
      default -> AssistantStepService.FINISH_STOP;
    };
  }

  private static int orZero(Integer value) {
    return value == null ? 0 : value;
  }

  private static long elapsed(long started) {
    return Math.max(1L, (System.nanoTime() - started) / NANOS_PER_MILLI);
  }
}

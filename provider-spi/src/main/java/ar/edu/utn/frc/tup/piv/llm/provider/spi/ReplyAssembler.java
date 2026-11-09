package ar.edu.utn.frc.tup.piv.llm.provider.spi;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Accumulates the pieces of a streamed answer (text, tool-call fragments, usage, finish reason) into a
 * {@link ProviderReply}, forwarding each piece to a {@link ProviderStreamListener} as it arrives. */
@SuppressWarnings({"PMD.CommentSize", "PMD.AvoidStringBufferField"})
public final class ReplyAssembler {
  /** Receives each piece as it arrives. */
  private final ProviderStreamListener listener;
  /** Visible text received so far. */
  private final StringBuilder visible = new StringBuilder();
  /** Tool calls in the order they started. */
  private final List<PendingCall> calls = new ArrayList<>();
  /** Tool calls by the index the provider gave them. */
  private final Map<Integer, PendingCall> byIndex = new HashMap<>();
  /** Backend or model fingerprint. */
  private String fingerprintValue;
  /** Why generation stopped. */
  private ProviderReply.FinishReason finishValue = ProviderReply.FinishReason.UNKNOWN;
  /** Input tokens reported. */
  private Integer inputTokens;
  /** Output tokens reported. */
  private Integer outputTokens;
  /** Reasoning tokens reported. */
  private Integer reasoningTokens;
  /** Input tokens served from the prompt cache. */
  private Integer cacheReadTokens;
  /** Input tokens written to the prompt cache. */
  private Integer cacheWriteTokens;

  /** @param listenerParam receiver of the pieces */
  public ReplyAssembler(ProviderStreamListener listenerParam) {
    this.listener = listenerParam;
  }

  /** @param delta next fragment of visible text; empty fragments are dropped */
  public void text(String delta) {
    if (delta != null && !delta.isEmpty()) {
      visible.append(delta);
      listener.onTextDelta(delta);
    }
  }

  /** Adds a fragment of the call at {@code index}; id and name arrive with the first one.
   * @param index position of the call in the answer
   * @param id call id, or {@code null} when this fragment does not carry it
   * @param name tool name, or {@code null}
   * @param argumentsFragment next piece of the arguments JSON, or {@code null} */
  public void toolDelta(int index, String id, String name, String argumentsFragment) {
    PendingCall call = byIndex.computeIfAbsent(index, key -> {
      PendingCall created = new PendingCall();
      calls.add(created);
      return created;
    });
    if (id != null && !id.isBlank()) {
      call.id = id;
    }
    if (name != null && !name.isBlank()) {
      call.name = name;
    }
    if (argumentsFragment != null) {
      call.arguments.append(argumentsFragment);
    }
  }

  /** Marks the call at {@code index} as fully received and forwards it.
   * @param index position of the call in the answer */
  public void toolDone(int index) {
    PendingCall call = byIndex.get(index);
    if (call != null) {
      emit(call);
    }
  }

  /** Adds a call that arrived whole and forwards it.
   * @param id call id
   * @param name tool name
   * @param argumentsJson arguments as JSON */
  public void toolComplete(String id, String name, String argumentsJson) {
    PendingCall call = new PendingCall();
    call.id = id;
    call.name = name;
    call.arguments.append(argumentsJson == null ? "" : argumentsJson);
    calls.add(call);
    emit(call);
  }

  /** Records usage counts; a {@code null} keeps what was reported before.
   * @param input input tokens
   * @param output output tokens
   * @param reasoning reasoning tokens
   * @param cacheRead tokens read from the prompt cache
   * @param cacheWrite tokens written to the prompt cache */
  public void usage(Integer input, Integer output, Integer reasoning, Integer cacheRead, Integer cacheWrite) {
    inputTokens = input == null ? inputTokens : input;
    outputTokens = output == null ? outputTokens : output;
    reasoningTokens = reasoning == null ? reasoningTokens : reasoning;
    cacheReadTokens = cacheRead == null ? cacheReadTokens : cacheRead;
    cacheWriteTokens = cacheWrite == null ? cacheWriteTokens : cacheWrite;
  }

  /** @param reason why generation stopped */
  public void finish(ProviderReply.FinishReason reason) {
    if (reason != null) {
      finishValue = reason;
    }
  }

  /** @param value backend or model fingerprint, ignored when blank */
  public void fingerprint(String value) {
    if (value != null && !value.isBlank()) {
      fingerprintValue = value.trim();
    }
  }

  /** @return whether any text or tool call has arrived */
  public boolean hasContent() {
    return !visible.isEmpty() || !calls.isEmpty();
  }

  /** @return the finish reason recorded so far */
  public ProviderReply.FinishReason finishReason() {
    return finishValue;
  }

  /** Forwards pending calls and the usage, then builds the reply.
   * @return the assembled reply */
  public ProviderReply build() {
    List<ToolCall> built = new ArrayList<>();
    for (PendingCall call : calls) {
      emit(call);
      built.add(call.toCall());
    }
    var usage = new ProviderReply.ReportedUsage(
        inputTokens, outputTokens, reasoningTokens, cacheReadTokens, cacheWriteTokens);
    listener.onUsage(usage);
    boolean inconclusive = finishValue == ProviderReply.FinishReason.STOP
        || finishValue == ProviderReply.FinishReason.UNKNOWN;
    ProviderReply.FinishReason reason = !built.isEmpty() && inconclusive
        ? ProviderReply.FinishReason.TOOL_USE : finishValue;
    return new ProviderReply(visible.toString(), inputTokens == null ? 0 : inputTokens,
        outputTokens == null ? 0 : outputTokens, fingerprintValue, usage, reason, built);
  }

  private void emit(PendingCall call) {
    if (!call.emitted) {
      call.emitted = true;
      listener.onToolCall(call.toCall());
    }
  }

  /** A tool call being received. */
  @SuppressWarnings("PMD.AvoidStringBufferField")
  private static final class PendingCall {
    /** Call id. */
    private String id;
    /** Tool name. */
    private String name;
    /** Arguments JSON received so far. */
    private final StringBuilder arguments = new StringBuilder();
    /** Whether the listener already got this call. */
    private boolean emitted;

    ToolCall toCall() {
      return new ToolCall(id, name, arguments.toString());
    }
  }
}

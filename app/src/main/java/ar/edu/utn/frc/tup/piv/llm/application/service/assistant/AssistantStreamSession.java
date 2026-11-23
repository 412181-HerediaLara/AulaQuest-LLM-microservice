package ar.edu.utn.frc.tup.piv.llm.application.service.assistant;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.AssistantStreaming;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.GuardAction;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderStreamListener;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.StreamControl;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ToolCall;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/** The streamed side of one step. Each provider attempt gets a fresh guard
 * and a fresh control; only the client's cancel carries over, and a second
 * attempt is refused once the first one sent or held any data. */
final class AssistantStreamSession {
  /** Receiver of what is released. */
  private final AssistantStepService.Events live;
  /** Which tool calls reach the caller. */
  private final ToolCallPolicy policy;
  /** Makes the output guard of an attempt, sending into {@link #live}. */
  private final Supplier<AssistantStreamGuard> guards;
  /** Tool calls already sent to the caller. */
  private final List<ToolCall> sent = new ArrayList<>();
  /** Whether the client cancelled. */
  private volatile boolean cancelled;
  /** Control of the attempt in flight. */
  private volatile StreamControl current;
  /** Guard of the attempt in flight. */
  private AssistantStreamGuard guard;
  /** Usage reported by the last attempt, or {@code null}. */
  private volatile ProviderReply.ReportedUsage lastUsage;

  /** @param liveParam receiver of what is released
   * @param policyParam which tool calls reach the caller
   * @param guardsParam makes the output guard of each attempt */
  AssistantStreamSession(AssistantStepService.Events liveParam, ToolCallPolicy policyParam,
      Supplier<AssistantStreamGuard> guardsParam) {
    this.live = liveParam;
    this.policy = policyParam;
    this.guards = guardsParam;
  }

  /** @return what the model adapter streams through */
  AssistantStreaming streaming() {
    return new AssistantStreaming(this::begin);
  }

  /** @return whether a new provider attempt may start: false once an earlier one
   * emitted or held text, or sent a tool call, to the client */
  synchronized boolean canRetry() {
    return guard == null || !(guard.hasEmitted() || guard.hasPending() || !sent.isEmpty());
  }

  private synchronized AssistantStreaming.Attempt begin() {
    if (!canRetry()) {
      throw new IllegalStateException("The stream already sent data: no second attempt");
    }
    AssistantStreamGuard attemptGuard = guards.get();
    StreamControl control = new StreamControl();
    guard = attemptGuard;
    current = control;
    if (cancelled) {
      control.cancel();
    }
    return new AssistantStreaming.Attempt(listener(attemptGuard), control);
  }

  private ProviderStreamListener listener(AssistantStreamGuard attemptGuard) {
    return new ProviderStreamListener() {
      @Override
      public void onTextDelta(String delta) {
        attemptGuard.accept(delta);
      }

      @Override
      public void onToolCall(ToolCall call) {
        accept(call);
      }

      @Override
      public void onUsage(ProviderReply.ReportedUsage reported) {
        lastUsage = reported;
      }
    };
  }

  private synchronized void accept(ToolCall call) {
    if (policy.admits(call, sent.size())) {
      sent.add(call);
      live.toolCall(call);
    }
  }

  /** Stops the attempt in flight and every later one. */
  void cancel() {
    cancelled = true;
    StreamControl control = current;
    if (control != null) {
      control.cancel();
    }
  }

  /** Releases what the last attempt still holds. */
  synchronized void finish() {
    if (guard != null) {
      guard.finish();
    }
  }

  /** @return the text released to the client */
  synchronized String emitted() {
    return guard == null ? "" : guard.emitted();
  }

  /** @return whether the guard stopped the stream for revealing the solution */
  synchronized boolean leaked() {
    return guard != null && guard.leaked();
  }

  /** @return lo que hizo el filtro de salida con el texto liberado */
  synchronized GuardAction guardAction() {
    return guard == null ? GuardAction.NONE : guard.action();
  }

  /** @return the tool calls sent to the client */
  synchronized List<ToolCall> sentCalls() {
    return List.copyOf(sent);
  }

  /** @return the usage of the last attempt, or {@code null} */
  ProviderReply.ReportedUsage usage() {
    return lastUsage;
  }
}

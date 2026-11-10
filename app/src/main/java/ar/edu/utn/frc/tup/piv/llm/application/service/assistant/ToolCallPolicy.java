package ar.edu.utn.frc.tup.piv.llm.application.service.assistant;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.Assistance;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ToolCall;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ToolDefinition;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/** Which tool calls reach the caller: only in AGENT, only declared tools and
 * no more than the per-step cap. The live stream and the result share it. */
final class ToolCallPolicy {
  /** Whether the level runs tools at all. */
  private final boolean enabled;
  /** Tool names the caller declared. */
  private final Set<String> declared;
  /** Cap of calls per step. */
  private final int cap;

  /** @param assistance level of the step
   * @param tools tools the caller declared
   * @param capParam cap of calls per step */
  ToolCallPolicy(Assistance assistance, List<ToolDefinition> tools, int capParam) {
    this.enabled = assistance.allowsTools();
    this.declared = tools.stream().map(ToolDefinition::name).collect(Collectors.toSet());
    this.cap = capParam;
  }

  /** @param call a call the model asked for
   * @param accepted calls of this step already accepted
   * @return whether this call goes to the caller */
  boolean admits(ToolCall call, int accepted) {
    return enabled && accepted < cap && declared.contains(call.name());
  }

  /** @param requested calls in the order the model asked for them
   * @return the calls the caller may run */
  List<ToolCall> filter(List<ToolCall> requested) {
    List<ToolCall> kept = new ArrayList<>();
    for (ToolCall call : requested) {
      if (admits(call, kept.size())) {
        kept.add(call);
      }
    }
    return List.copyOf(kept);
  }
}

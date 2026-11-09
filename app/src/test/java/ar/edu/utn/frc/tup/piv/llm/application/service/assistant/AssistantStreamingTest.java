package ar.edu.utn.frc.tup.piv.llm.application.service.assistant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AssistantRegistryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.VerificationIdempotencyPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.Assistance;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AssistanceGuard;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AssistantConversation;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.ModelRun;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ChatMessage;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.StreamCancelledException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ToolCall;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ToolDefinition;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** The guard over a streamed answer, and the step streamed from a fake adapter. */
class AssistantStreamingTest {
  private static final String SOLUTION = "int total = 0; for (int v : values) { total += v; } return total;";

  private final ModelInvocationService models = mock(ModelInvocationService.class);
  private final VerificationIdempotencyPort idempotency = mock(VerificationIdempotencyPort.class);
  private final AssistantRegistryPort registry = mock(AssistantRegistryPort.class);
  private final OrganizationScopeContext organizations = mock(OrganizationScopeContext.class);
  private final UUID student = UUID.randomUUID();
  private final CallerIdentity actor = new CallerIdentity("practical-challenge-service", student, "req", "trace");
  private AssistantStepService service;

  @BeforeEach
  void setUp() {
    when(idempotency.replay(anyString(), any(), any(), anyString())).thenReturn(Optional.empty());
    when(registry.tryConsume(any(), any(), any(), anyInt())).thenReturn(true);
    when(registry.turnFor(any(), org.mockito.ArgumentMatchers.anyBoolean())).thenReturn(UUID.randomUUID());
    when(organizations.organizationId()).thenReturn(Optional.of(UUID.randomUUID()));
    var settings = new AssistantSettings();
    settings.setStepTimeoutMs(30_000);
    settings.setMaxBlockLines(5);
    settings.setMaxContextChars(2000);
    settings.setMaxRequestChars(100_000);
    settings.setMaxMessages(20);
    settings.setMaxToolCalls(2);
    settings.setAssistedDailySteps(150);
    settings.setAgentDailySteps(300);
    settings.setSocraticDailySteps(60);
    settings.setMaxOutputTokens(1024);
    service = new AssistantStepService(models,
        new AssistantStepService.Ports(registry, idempotency, new ObjectMapper()),
        new AssistantStepService.Gates(null, null, new AssistantInFlight()), settings, organizations,
        Clock.fixed(Instant.parse("2026-11-09T12:00:00Z"), ZoneOffset.UTC));
  }

  private AssistantStepService.Command command(Assistance level, List<ToolDefinition> tools, String expected) {
    return new AssistantStepService.Command(UUID.randomUUID(), level, List.of(ChatMessage.user("How do I sum?")),
        tools, expected, new AssistantStepService.AttemptContext(UUID.randomUUID(), student, UUID.randomUUID(),
            "PRACTICE", "java"), "en");
  }

  /** Plays the deltas into the listener the way a provider adapter would. */
  private void providerSays(List<String> deltas, ToolCall... calls) {
    org.mockito.Mockito.doAnswer(call -> {
      AssistantConversation conversation = call.getArgument(0);
      var streaming = conversation.streaming();
      assertThat(streaming).isNotNull();
      streaming.attemptStarted().run();
      deltas.forEach(streaming.listener()::onTextDelta);
      for (ToolCall tool : calls) {
        streaming.listener().onToolCall(tool);
      }
      return new ModelInvocationResult(String.join("", deltas), "anthropic", "claude", 11, 7).withCompletion(
          new ModelInvocationResult.Completion(ModelRun.FinishReason.STOP, null, List.of(calls)));
    }).when(models).invokeAssistant(any(), any(), any(), nullable(CallerIdentity.class));
  }

  /** Collects what the step releases. */
  private static class Collector implements AssistantStepService.Events {
    final List<String> order = new ArrayList<>();
    final StringBuilder text = new StringBuilder();
    final List<ToolCall> calls = new ArrayList<>();
    private String stepId;

    @Override
    public void started(String id) {
      stepId = id;
      order.add("step");
    }

    @Override
    public void textDelta(String piece) {
      text.append(piece);
      order.add("text");
    }

    @Override
    public void toolCall(ToolCall call) {
      calls.add(call);
      order.add("tool");
    }
  }

  @Test
  void proseFlowsLineByLineAndACodeBlockSplitAcrossDeltasIsReleasedWhole() {
    providerSays(List.of("Use an accum", "ulator.\nThen:\n``", "`java\nint tot", "al = 0;\n``", "`\nDone.\n"));
    var out = new Collector();

    var result = service.stream(command(Assistance.ASSISTED, List.of(), null), actor, out);

    assertThat(out.text.toString()).isEqualTo("Use an accumulator.\nThen:\n```java\nint total = 0;\n```\nDone.\n");
    assertThat(out.order.get(0)).isEqualTo("step");
    assertThat(out.text.toString().indexOf("```java")).isGreaterThan(out.text.toString().indexOf("Then:"));
    assertThat(result.content()).isEqualTo(out.text.toString());
    assertThat(result.codeFragments()).hasSize(1);
    assertThat(result.codeFragments().get(0).fingerprint()).startsWith("sha256:");
    assertThat(result.finishReason()).isEqualTo("stop");
    assertThat(result.usage().promptTokens()).isEqualTo(11);
  }

  @Test
  void aBlockOverTheLineCapOrRevealingTheSolutionNeverReachesTheClient() {
    String longBlock = "```java\n" + "int a = 1;\n".repeat(8) + "```\n";
    providerSays(List.of("Here:\n", longBlock.substring(0, 20), longBlock.substring(20), "Bye.\n"));
    var tooLong = new Collector();
    service.stream(command(Assistance.ASSISTED, List.of(), null), actor, tooLong);
    assertThat(tooLong.text.toString()).doesNotContain("int a = 1;").contains("Here:").contains("Bye.");

    providerSays(List.of("Try:\n```java\n", SOLUTION, "\n```\n"));
    var leaking = new Collector();
    service.stream(command(Assistance.ASSISTED, List.of(), SOLUTION), actor, leaking);
    assertThat(leaking.text.toString()).doesNotContain("total += v;");
  }

  @Test
  void aCodeLineInProseIsHiddenBeforeItIsReleased() {
    providerSays(List.of("Fine idea.\nfor (int i = 0; i < n; i++) {\n  total += a[i];\n}\nThat is it.\n"));
    var out = new Collector();

    service.stream(command(Assistance.ASSISTED, List.of(), null), actor, out);

    assertThat(out.text.toString()).doesNotContain("total += a[i];").contains("Fine idea.").contains("That is it.");
  }

  @Test
  void toolCallsGoOutAsTheyCompleteAndOnlyDeclaredOnesForAgent() {
    var declared = List.of(new ToolDefinition("apply_patch", "edit", null));
    providerSays(List.of("Patching.\n"), new ToolCall("c1", "apply_patch", "{}"), new ToolCall("c2", "rm_rf", "{}"));
    var out = new Collector();

    var result = service.stream(command(Assistance.AGENT, declared, null), actor, out);

    assertThat(out.calls).extracting(ToolCall::name).containsExactly("apply_patch");
    assertThat(out.order).containsSubsequence("step", "text", "tool");
    assertThat(result.toolCalls()).extracting(ToolCall::name).containsExactly("apply_patch");
    assertThat(result.finishReason()).isEqualTo("tool_calls");
  }

  @Test
  void aSecondProviderAttemptAfterBytesWentOutIsRefused() {
    when(models.invokeAssistant(any(), any(), any(), nullable(CallerIdentity.class))).thenAnswer(call -> {
      AssistantConversation conversation = call.getArgument(0);
      conversation.streaming().attemptStarted().run();
      conversation.streaming().listener().onTextDelta("First attempt text.\n");
      conversation.streaming().attemptStarted().run();
      return null;
    });

    assertThatThrownBy(() -> service.stream(command(Assistance.ASSISTED, List.of(), null), actor,
        new Collector())).isInstanceOf(RuntimeException.class);
  }

  @Test
  void cancellingMidStreamAbortsTheProviderCallAndEndsCancelled() {
    var started = new java.util.concurrent.atomic.AtomicReference<String>();
    var controlSeen = new java.util.concurrent.atomic.AtomicReference<ar.edu.utn.frc.tup.piv.llm.provider.spi.StreamControl>();
    when(models.invokeAssistant(any(), any(), any(), nullable(CallerIdentity.class))).thenAnswer(call -> {
      AssistantConversation conversation = call.getArgument(0);
      controlSeen.set(conversation.streaming().control());
      conversation.streaming().listener().onTextDelta("Partial line.\n");
      assertThat(service.cancel(started.get())).isTrue();
      throw new StreamCancelledException();
    });
    var out = new Collector() {
      @Override
      public void started(String id) {
        super.started(id);
        started.set(id);
      }
    };

    var result = service.stream(command(Assistance.ASSISTED, List.of(), null), actor, out);

    assertThat(controlSeen.get().isCancelled()).isTrue();
    assertThat(result.finishReason()).isEqualTo("cancelled");
    assertThat(out.text.toString()).isEqualTo("Partial line.\n");
    ArgumentCaptor<AssistantRegistryPort.StepEnd> end = ArgumentCaptor.forClass(AssistantRegistryPort.StepEnd.class);
    verify(registry).stepEnded(any(), end.capture());
    assertThat(end.getValue().status()).isEqualTo("CANCELLED");
    assertThat(Thread.currentThread().isInterrupted()).isFalse();
  }

  @Test
  void theGuardReleasesAnUnclosedBlockAsABlockAtTheEnd() {
    var released = new ArrayList<String>();
    var guard = new AssistantStreamGuard(new AssistanceGuard(5), new AssistanceGuard.Review(Assistance.ASSISTED, 1,
        null, "medium", "q", "en"), (Consumer<String>) released::add);

    guard.accept("Look:\n```java\nint x = 1;\n");
    assertThat(String.join("", released)).isEqualTo("Look:\n");
    guard.finish();

    assertThat(String.join("", released)).contains("int x = 1;");
    assertThat(guard.hasEmitted()).isTrue();
  }

  @Test
  void theCacheHitOfTheProviderIsPersistedWithTheStep() {
    org.mockito.Mockito.doAnswer(call -> {
      AssistantConversation conversation = call.getArgument(0);
      conversation.streaming().listener().onTextDelta("Hello.\n");
      return new ModelInvocationResult("Hello.\n", "anthropic", "claude", 100, 7).withCompletion(
          new ModelInvocationResult.Completion(ModelRun.FinishReason.STOP, null, List.of(), 25));
    }).when(models).invokeAssistant(any(), any(), any(), nullable(CallerIdentity.class));

    var result = service.stream(command(Assistance.ASSISTED, List.of(), null), actor, new Collector());

    assertThat(result.usage().cachedTokens()).isEqualTo(25);
    ArgumentCaptor<AssistantRegistryPort.StepEnd> end = ArgumentCaptor.forClass(AssistantRegistryPort.StepEnd.class);
    verify(registry).stepEnded(any(), end.capture());
    assertThat(end.getValue().usage().cachedTokens()).isEqualTo(25);
    assertThat(end.getValue().usage().promptTokens()).isEqualTo(100);
  }
}

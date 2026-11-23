package ar.edu.utn.frc.tup.piv.llm.application.service.assistant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AssistantRegistryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.VerificationIdempotencyPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.Assistance;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AssistanceGuard;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AssistantConversation;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.GuardAction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.ModelRun;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ChatMessage;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.StreamCancelledException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ToolCall;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ToolDefinition;
import com.fasterxml.jackson.databind.ObjectMapper;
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
    when(registry.turnFor(any(), org.mockito.ArgumentMatchers.anyBoolean())).thenReturn(UUID.randomUUID());
    when(registry.continuesOpenTurn(any())).thenReturn(true);
    when(organizations.organizationId()).thenReturn(Optional.of(UUID.randomUUID()));
    var settings = new AssistantSettings();
    settings.setStepTimeoutMs(30_000);
    settings.setMaxBlockLines(5);
    settings.setMaxContextChars(2000);
    settings.setMaxRequestChars(100_000);
    settings.setMaxMessages(20);
    settings.setMaxToolCalls(2);
    settings.setMaxOutputTokens(1024);
    service = new AssistantStepService(models,
        new AssistantStepService.Ports(registry, idempotency, new ObjectMapper()),
        new AssistantStepService.Gates(null, null, new AssistantInFlight()), settings, organizations);
  }

  private AssistantStepService.Command command(Assistance level, List<ToolDefinition> tools, String expected) {
    return new AssistantStepService.Command(UUID.randomUUID(), level, List.of(ChatMessage.user("How do I sum?")),
        tools, expected, new AssistantStepService.AttemptContext(UUID.randomUUID(), student, UUID.randomUUID(),
            "PRACTICE", "java"), "en");
  }

  /** Plays the deltas into the listener the way a provider adapter would. */
  private void providerSays(List<String> deltas, ToolCall... calls) {
    org.mockito.Mockito.doAnswer(call -> {
      AssistantConversation conversation = call.getArgument(1);
      assertThat(conversation.streaming()).isNotNull();
      var attempt = conversation.streaming().begin();
      deltas.forEach(attempt.listener()::onTextDelta);
      for (ToolCall tool : calls) {
        attempt.listener().onToolCall(tool);
      }
      return new ModelInvocationResult(String.join("", deltas), "anthropic", "claude", 11, 7).withCompletion(
          new ModelInvocationResult.Completion(ModelRun.FinishReason.STOP, null, List.of(calls)));
    }).when(models).invokeAssistant(any(), any(), any(), any(), nullable(CallerIdentity.class));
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
  void theGuardActionOfAStreamIsNoneTrimmedOrSolutionHidden() {
    providerSays(List.of("Use an accumulator.\n"));
    assertThat(service.stream(command(Assistance.ASSISTED, List.of(), SOLUTION), actor, new Collector())
        .guardAction()).isEqualTo(GuardAction.NONE);

    providerSays(List.of("Here:\n", "```java\n" + "int a = 1;\n".repeat(8) + "```\n"));
    assertThat(service.stream(command(Assistance.ASSISTED, List.of(), null), actor, new Collector())
        .guardAction()).isEqualTo(GuardAction.TRIMMED);

    providerSays(List.of("Fine.\nfor (int i = 0; i < n; i++) {\n  total += a[i];\n}\n"));
    assertThat(service.stream(command(Assistance.ASSISTED, List.of(), null), actor, new Collector())
        .guardAction()).isEqualTo(GuardAction.TRIMMED);

    providerSays(List.of("Try:\n```java\n", SOLUTION, "\n```\n"));
    assertThat(service.stream(command(Assistance.ASSISTED, List.of(), SOLUTION), actor, new Collector())
        .guardAction()).isEqualTo(GuardAction.SOLUTION_HIDDEN);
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
    when(models.invokeAssistant(any(), any(), any(), any(), nullable(CallerIdentity.class))).thenAnswer(call -> {
      AssistantConversation conversation = call.getArgument(1);
      conversation.streaming().begin().listener().onTextDelta("First attempt text.\n");
      conversation.streaming().begin();
      return null;
    });

    assertThatThrownBy(() -> service.stream(command(Assistance.ASSISTED, List.of(), null), actor,
        new Collector())).isInstanceOf(RuntimeException.class);
  }

  private static RuntimeException leakedMarkup() {
    return new ProviderException("TOOL_CALL_MARKUP_UNPARSED", "unreadable", null,
        ProviderFailure.of(ProviderFailureCategory.PROVIDER_FAILURE));
  }

  @Test
  void aStreamedStepThatAlreadyReleasedTextIsNotRetriedAfterLeakedMarkup() {
    when(models.invokeAssistant(any(), any(), any(), any(), nullable(CallerIdentity.class))).thenAnswer(call -> {
      AssistantConversation conversation = call.getArgument(1);
      conversation.streaming().begin().listener().onTextDelta("Already shown.\n");
      throw leakedMarkup();
    });

    assertThatThrownBy(() -> service.stream(command(Assistance.ASSISTED, List.of(), null), actor, new Collector()))
        .isInstanceOf(CodedException.class);
    verify(models, org.mockito.Mockito.times(1))
        .invokeAssistant(any(), any(), any(), any(), nullable(CallerIdentity.class));
  }

  @Test
  void aStreamedStepThatSentNothingIsRetriedOnceAfterLeakedMarkup() {
    var attempts = new java.util.concurrent.atomic.AtomicInteger();
    when(models.invokeAssistant(any(), any(), any(), any(), nullable(CallerIdentity.class))).thenAnswer(call -> {
      AssistantConversation conversation = call.getArgument(1);
      var attempt = conversation.streaming().begin();
      if (attempts.incrementAndGet() == 1) {
        throw leakedMarkup();
      }
      attempt.listener().onTextDelta("Fixed.\n");
      return new ModelInvocationResult("Fixed.\n", "anthropic", "claude", 1, 1);
    });
    var live = new Collector();

    service.stream(command(Assistance.ASSISTED, List.of(), null), actor, live);

    assertThat(attempts).hasValue(2);
    assertThat(live.text.toString()).contains("Fixed.");
  }

  @Test
  void cancellingMidStreamAbortsTheProviderCallAndEndsCancelled() {
    var started = new java.util.concurrent.atomic.AtomicReference<String>();
    var controlSeen = new java.util.concurrent.atomic.AtomicReference<ar.edu.utn.frc.tup.piv.llm.provider.spi.StreamControl>();
    when(models.invokeAssistant(any(), any(), any(), any(), nullable(CallerIdentity.class))).thenAnswer(call -> {
      AssistantConversation conversation = call.getArgument(1);
      var attempt = conversation.streaming().begin();
      controlSeen.set(attempt.control());
      attempt.listener().onTextDelta("Partial line.\n");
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

  private static String streamed(Assistance level, String text) {
    var released = new ArrayList<String>();
    var guard = new AssistantStreamGuard(new AssistanceGuard(5), new AssistanceGuard.Review(level, 1,
        null, "medium", "q", "en"), (Consumer<String>) released::add);
    guard.accept(text);
    guard.finish();
    return String.join("", released);
  }

  @Test
  void agentProseKeepsCodeShapedLinesWhileOtherLevelsHideThem() {
    String text = "Set it:\nserver.port=8081;\nint port = 8081;\nDone.\n";
    assertThat(streamed(Assistance.AGENT, text)).isEqualTo(text);
    assertThat(streamed(Assistance.ASSISTED, text)).doesNotContain("int port");
    assertThat(streamed(Assistance.SOCRATIC_TUTOR, text)).doesNotContain("int port");
  }

  @Test
  void agentBlockOverTheCapIsStillHidden() {
    String text = "Look:\n```java\n" + "int a = 1;\n".repeat(6) + "```\n";
    assertThat(streamed(Assistance.AGENT, text)).doesNotContain("int a = 1;");
  }

  @Test
  void theCacheHitOfTheProviderIsPersistedWithTheStep() {
    org.mockito.Mockito.doAnswer(call -> {
      AssistantConversation conversation = call.getArgument(1);
      conversation.streaming().begin().listener().onTextDelta("Hello.\n");
      return new ModelInvocationResult("Hello.\n", "anthropic", "claude", 100, 7).withCompletion(
          new ModelInvocationResult.Completion(ModelRun.FinishReason.STOP, null, List.of(), 25));
    }).when(models).invokeAssistant(any(), any(), any(), any(), nullable(CallerIdentity.class));

    var result = service.stream(command(Assistance.ASSISTED, List.of(), null), actor, new Collector());

    assertThat(result.usage().cachedTokens()).isEqualTo(25);
    ArgumentCaptor<AssistantRegistryPort.StepEnd> end = ArgumentCaptor.forClass(AssistantRegistryPort.StepEnd.class);
    verify(registry).stepEnded(any(), end.capture());
    assertThat(end.getValue().usage().cachedTokens()).isEqualTo(25);
    assertThat(end.getValue().usage().promptTokens()).isEqualTo(100);
  }

  private static final String PROSE_SOLUTION = "accumulate every value and return the total";

  @Test
  void aSolutionWrittenAsProseAcrossLinesNeverReachesTheClient() {
    providerSays(List.of("Here is the idea.\nFirst accumulate every value\n", "and return the total.\nBye.\n"));
    var out = new Collector();

    var result = service.stream(command(Assistance.ASSISTED, List.of(), PROSE_SOLUTION), actor, out);

    assertThat(out.text.toString()).doesNotContain("return the total").contains("Here is the idea.")
        .contains(ar.edu.utn.frc.tup.piv.llm.domain.ai.OutputAntiLeakGuard.safeReplacement("en"))
        .doesNotContain("Bye.");
    assertThat(result.content()).isEqualTo(out.text.toString());
    assertThat(result.finishReason()).isEqualTo("content_filter");
  }

  @Test
  void aSolutionSplitInTwoBlocksUnderTheLineCapIsStoppedAtTheSecondBlock() {
    providerSays(List.of("Start:\n```java\nint total = 0;\nfor (int v : values) {\n```\n",
        "Then:\n```java\ntotal += v;\n}\nreturn total;\n```\nDone.\n"));
    var out = new Collector();

    var result = service.stream(command(Assistance.ASSISTED, List.of(), SOLUTION), actor, out);

    assertThat(out.text.toString()).doesNotContain("return total;").doesNotContain("Done.");
    assertThat(result.finishReason()).isEqualTo("content_filter");
  }

  @Test
  void agentSolutionWrittenAsProseAcrossLinesNeverReachesTheClient() {
    providerSays(List.of("Here is the idea.\nFirst accumulate every value\n", "and return the total.\nBye.\n"));
    var out = new Collector();

    var result = service.stream(command(Assistance.AGENT, List.of(), PROSE_SOLUTION), actor, out);

    assertThat(out.text.toString()).doesNotContain("return the total").contains("Here is the idea.")
        .contains(ar.edu.utn.frc.tup.piv.llm.domain.ai.OutputAntiLeakGuard.safeReplacement("en"))
        .doesNotContain("Bye.");
    assertThat(result.content()).isEqualTo(out.text.toString());
    assertThat(result.finishReason()).isEqualTo("content_filter");
  }

  @Test
  void agentSolutionSplitInTwoBlocksUnderTheLineCapIsStoppedAtTheSecondBlock() {
    providerSays(List.of("Start:\n```java\nint total = 0;\nfor (int v : values) {\n```\n",
        "Then:\n```java\ntotal += v;\n}\nreturn total;\n```\nDone.\n"));
    var out = new Collector();

    var result = service.stream(command(Assistance.AGENT, List.of(), SOLUTION), actor, out);

    assertThat(out.text.toString()).doesNotContain("return total;").doesNotContain("Done.");
    assertThat(result.finishReason()).isEqualTo("content_filter");
  }

  @Test
  void aCancelAfterABlockWentOutKeepsItsFingerprintAndIsNotTheAnswerOfTheKey() {
    var started = new java.util.concurrent.atomic.AtomicReference<String>();
    when(models.invokeAssistant(any(), any(), any(), any(), nullable(CallerIdentity.class))).thenAnswer(call -> {
      AssistantConversation conversation = call.getArgument(1);
      var attempt = conversation.streaming().begin();
      attempt.listener().onTextDelta("Look:\n```java\nint x = 1;\n```\nand then");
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

    assertThat(result.finishReason()).isEqualTo("cancelled");
    assertThat(result.content()).isEqualTo(out.text.toString()).contains("int x = 1;");
    assertThat(result.codeFragments()).hasSize(1);
    ArgumentCaptor<AssistantRegistryPort.StepEnd> end = ArgumentCaptor.forClass(AssistantRegistryPort.StepEnd.class);
    verify(registry).stepEnded(any(), end.capture());
    assertThat(end.getValue().status()).isEqualTo("CANCELLED");
    assertThat(end.getValue().codeBlocks()).isEqualTo(1);
    verify(idempotency).release(anyString(), any(), any());
    verify(idempotency, org.mockito.Mockito.never()).complete(anyString(), any(), any(), any(), any());
  }

  @Test
  void aCancelBeforeAnythingWentOutEndsTheStepAsCancelled() {
    var started = new java.util.concurrent.atomic.AtomicReference<String>();
    when(models.invokeAssistant(any(), any(), any(), any(), nullable(CallerIdentity.class))).thenAnswer(call -> {
      AssistantConversation conversation = call.getArgument(1);
      conversation.streaming().begin();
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

    assertThat(result.finishReason()).isEqualTo("cancelled");
    assertThat(result.content()).isEmpty();
    ArgumentCaptor<AssistantRegistryPort.StepEnd> end = ArgumentCaptor.forClass(AssistantRegistryPort.StepEnd.class);
    verify(registry).stepEnded(any(), end.capture());
    assertThat(end.getValue().status()).isEqualTo("CANCELLED");
    verify(idempotency).release(anyString(), any(), any());
  }

  @Test
  void aCancelRightAfterTheAdmissionStopsTheStepBeforeTheProvider() {
    // The classifier now runs at admission, before the step id exists: the first window to cancel is
    // the one that opens when the step starts, with the classification already done.
    var started = new java.util.concurrent.atomic.AtomicReference<String>();
    var classifier = org.mockito.Mockito.mock(ar.edu.utn.frc.tup.piv.llm.application.service.TutorIntentClassifier.class);
    when(classifier.isEnabled()).thenReturn(true);
    when(classifier.classify(anyString(), any(), any())).thenReturn(
        new ar.edu.utn.frc.tup.piv.llm.application.service.TutorIntentClassifier.Classification(null, null, 0L, null));
    var controls = new ArrayList<ar.edu.utn.frc.tup.piv.llm.provider.spi.StreamControl>();
    when(models.invokeAssistant(any(), any(), any(), any(), nullable(CallerIdentity.class))).thenAnswer(call -> {
      AssistantConversation conversation = call.getArgument(1);
      var attempt = conversation.streaming().begin();
      controls.add(attempt.control());
      attempt.control().throwIfStopped();
      return null;
    });
    service = serviceWith(classifier);
    var out = new Collector() {
      @Override
      public void started(String id) {
        super.started(id);
        started.set(id);
        assertThat(service.cancel(id)).isTrue();
      }
    };

    var result = service.stream(command(Assistance.ASSISTED, List.of(), null), actor, out);

    assertThat(started.get()).isNotNull();
    assertThat(controls).hasSize(1);
    assertThat(controls.get(0).isCancelled()).isTrue();
    assertThat(result.finishReason()).isEqualTo("cancelled");
  }

  @Test
  void eachProviderAttemptHasItsOwnControlSoATimeoutCanFallBack() {
    var controls = new ArrayList<ar.edu.utn.frc.tup.piv.llm.provider.spi.StreamControl>();
    when(models.invokeAssistant(any(), any(), any(), any(), nullable(CallerIdentity.class))).thenAnswer(call -> {
      AssistantConversation conversation = call.getArgument(1);
      var first = conversation.streaming().begin();
      controls.add(first.control());
      first.control().expire();
      var second = conversation.streaming().begin();
      controls.add(second.control());
      second.control().throwIfStopped();
      second.listener().onTextDelta("From the fallback.\n");
      return new ModelInvocationResult("From the fallback.\n", "gemini", "flash", 3, 4);
    });
    var out = new Collector();

    var result = service.stream(command(Assistance.ASSISTED, List.of(), null), actor, out);

    assertThat(controls.get(0)).isNotSameAs(controls.get(1));
    assertThat(controls.get(1).isExpired()).isFalse();
    assertThat(result.content()).isEqualTo("From the fallback.\n");
    assertThat(result.usage().provider()).isEqualTo("gemini");
  }

  @Test
  void aSecondAttemptIsRefusedWhenTheFirstLeftTextOrAnOpenBlockPending() {
    when(models.invokeAssistant(any(), any(), any(), any(), nullable(CallerIdentity.class))).thenAnswer(call -> {
      AssistantConversation conversation = call.getArgument(1);
      conversation.streaming().begin().listener().onTextDelta("Half a line, no newline");
      conversation.streaming().begin();
      return null;
    });
    assertThatThrownBy(() -> service.stream(command(Assistance.ASSISTED, List.of(), null), actor,
        new Collector())).isInstanceOf(RuntimeException.class);

    org.mockito.Mockito.doAnswer(call -> {
      AssistantConversation conversation = call.getArgument(1);
      conversation.streaming().begin().listener().onTextDelta("```java\nint x");
      conversation.streaming().begin();
      return null;
    }).when(models).invokeAssistant(any(), any(), any(), any(), nullable(CallerIdentity.class));
    var out = new Collector();
    assertThatThrownBy(() -> service.stream(command(Assistance.ASSISTED, List.of(), null), actor, out))
        .isInstanceOf(RuntimeException.class);
    assertThat(out.text.toString()).isEmpty();
  }

  @Test
  void liveToolCallsAndTheResultUseTheSamePolicy() {
    var declared = List.of(new ToolDefinition("apply_patch", "edit", null));
    providerSays(List.of("Patching.\n"), new ToolCall("c1", "apply_patch", "{}"),
        new ToolCall("c2", "apply_patch", "{}"), new ToolCall("c3", "apply_patch", "{}"));
    var out = new Collector();

    var result = service.stream(command(Assistance.AGENT, declared, null), actor, out);

    assertThat(out.calls).hasSize(2);
    assertThat(result.toolCalls()).isEqualTo(out.calls);
  }

  private AssistantStepService serviceWith(
      ar.edu.utn.frc.tup.piv.llm.application.service.TutorIntentClassifier classifier) {
    var settings = new AssistantSettings();
    settings.setStepTimeoutMs(30_000);
    settings.setMaxBlockLines(5);
    settings.setMaxContextChars(2000);
    settings.setMaxRequestChars(100_000);
    settings.setMaxMessages(20);
    settings.setMaxToolCalls(2);
    settings.setMaxOutputTokens(1024);
    return new AssistantStepService(models,
        new AssistantStepService.Ports(registry, idempotency, new ObjectMapper()),
        new AssistantStepService.Gates(classifier, null, new AssistantInFlight()), settings, organizations);
  }
}

package ar.edu.utn.frc.tup.piv.llm.application.service.assistant;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.functiongate.FunctionGateException;
import ar.edu.utn.frc.tup.piv.llm.application.service.AssistancePromptCatalog;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.StudentKeyRouting;
import ar.edu.utn.frc.tup.piv.llm.application.service.TutorIntentClassifier;
import ar.edu.utn.frc.tup.piv.llm.application.service.assistant.AssistantStepService.Admission;
import ar.edu.utn.frc.tup.piv.llm.application.service.assistant.AssistantStepService.Command;
import ar.edu.utn.frc.tup.piv.llm.application.service.assistant.AssistantStepService.Events;
import ar.edu.utn.frc.tup.piv.llm.application.service.assistant.AssistantStepService.Result;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayTargetRevision;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.IndividualBudgetInvocation;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.LogicalInvocationRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.Assistance;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AssistanceGuard;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AssistantConversation;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.GuardAction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.TutorIntent;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Runs an admitted step: registry, cancel handle, intent label, the model
 * call through the chain of the level's function and the level's output filter. */
final class AssistantStepRunner {
  /** log. */
  private static final Logger LOG = LoggerFactory.getLogger(AssistantStepRunner.class);
  /** Registry status of a step that ended normally. */
  private static final String COMPLETED = "COMPLETED";
  /** Registry status of a cancelled step. */
  private static final String CANCELLED = "CANCELLED";
  /** Code of the provider failure raised for a tool call leaked as unreadable text. */
  private static final String MARKUP_UNPARSED = "TOOL_CALL_MARKUP_UNPARSED";
  /** Least time left in the step for a second attempt to be worth making. */
  private static final Duration MIN_RETRY_BUDGET = Duration.ofSeconds(2);
  /** Routing reason of the calls that use no key of the student. */
  private static final String ROUTING_ORG = "ORG";

  /** models. */
  private final ModelInvocationService models;
  /** settings. */
  private final AssistantSettings settings;
  /** Gates: classifier, individual budget and running steps. */
  private final AssistantStepService.Gates gates;
  /** Registry of the steps. */
  private final AssistantStepLedger ledger;
  /** prompts. */
  private final AssistancePromptCatalog prompts = new AssistancePromptCatalog();

  /** @param modelsParam model gateway
   * @param settingsParam limits
   * @param gatesParam classifier, budget and running steps
   * @param ledgerParam registry of the steps */
  AssistantStepRunner(ModelInvocationService modelsParam, AssistantSettings settingsParam,
      AssistantStepService.Gates gatesParam, AssistantStepLedger ledgerParam) {
    this.models = modelsParam;
    this.settings = settingsParam;
    this.gates = gatesParam;
    this.ledger = ledgerParam;
  }

  /** @param admission the admitted step
   * @param onStarted receives the public step id once it can be cancelled
   * @param live receives the streamed events, or {@code null} for JSON
   * @return the answer */
  Result run(Admission admission, Consumer<String> onStarted, Events live) {
    Command command = admission.command();
    UUID stepUuid = admission.stepUuid();
    AssistantStreamSession session = live == null ? null : session(command, live);
    AssistantInFlight inFlight = gates.inFlight();
    try {
      ledger.start(command, stepUuid, admission.fingerprint());
      // Registered before the step event, so a cancel in the classifier window works.
      inFlight.register(stepUuid, admission.organization(), command.context().studentId(),
          session == null ? null : session::cancel);
      if (admission.abandoned().get()) {
        inFlight.cancel(stepUuid, admission.organization());
      }
      onStarted.accept(admission.stepId());
      return answer(admission, session);
    } finally {
      inFlight.finish(stepUuid);
    }
  }

  private AssistantStreamSession session(Command command, Events live) {
    var review = AssistantResults.review(command);
    var guard = new AssistanceGuard(settings.maxBlockLines());
    return new AssistantStreamSession(live, policy(command),
        () -> new AssistantStreamGuard(guard, review, live::textDelta));
  }

  private Result answer(Admission admission, AssistantStreamSession session) {
    Command command = admission.command();
    UUID stepUuid = admission.stepUuid();
    String stepId = admission.stepId();
    long started = System.nanoTime();
    String lastUser = AssistantRequests.lastUserText(command.messages());
    // Classified once at admission (a tool result continues the turn); the
    // model call below replaces the routing reason with its own.
    var attribution = new AiCallAttribution(AiCallDomain.ASSISTANT, command.context().courseId(),
        command.context().studentId(), ROUTING_ORG);
    var classification = admission.classification();
    String label = IntentLabels.of(classification, lastUser);
    if (blocks(classification, command.assistance())) {
      Result blocked = AssistantResults.withClassifier(AssistantResults.refused(stepId,
          classification.intent().notice(command.responseLanguage()), label), classification);
      ledger.end(stepUuid, COMPLETED, blocked, null, started);
      return blocked;
    }
    var prompt = prompts.assistant(command.assistance());
    AssistantConversation conversation = new AssistantConversationFactory(
        settings.caps(command.assistance()).maxContextChars()).conversation(command, prompt.system());
    final AssistantConversation sent = session == null
        ? conversation : conversation.withStreaming(session.streaming());
    AssistantInFlight inFlight = gates.inFlight();
    try {
      Called called = AiCallScope.with(attribution, () -> call(admission, attribution, sent, session));
      ModelInvocationResult model = called.model();
      if (session != null) {
        session.finish();
      }
      boolean cancelled = inFlight.isCancelled(stepUuid);
      Result result = cancelled ? AssistantResults.partial(stepId, label, session, model, started)
          : AssistantResults.answered(stepId, label, model, delivered(command, model, session), started);
      result = AssistantResults.withSkipped(AssistantResults.withClassifier(result, classification),
          called.choice().skipped());
      settle(session, cancelled);
      ledger.end(stepUuid, cancelled ? CANCELLED : COMPLETED, result, prompt.version(), started);
      return result;
    } catch (RuntimeException failure) {
      if (inFlight.isCancelled(stepUuid)) {
        Result result = AssistantResults.withClassifier(
            AssistantResults.partial(stepId, label, session, null, started), classification);
        settle(session, true);
        ledger.end(stepUuid, CANCELLED, result, prompt.version(), started);
        return result;
      }
      ledger.end(stepUuid, "FAILED", AssistantResults.withClassifier(AssistantResults.failed(stepId, label),
          classification), prompt.version(), started);
      throw unavailable(failure);
    }
  }

  // JSON: the whole answer goes through the filter; a stream: what the guard
  // released.
  private AssistantResults.Delivered delivered(Command command, ModelInvocationResult model,
      AssistantStreamSession session) {
    if (session != null) {
      return new AssistantResults.Delivered(session.emitted(), session.sentCalls(), session.leaked(),
          session.guardAction());
    }
    String text = model.text() == null ? "" : model.text();
    var verdict = text.isBlank() ? null
        : new AssistanceGuard(settings.maxBlockLines()).review(AssistantResults.review(command), text);
    return new AssistantResults.Delivered(verdict == null ? text : verdict.message(),
        policy(command).filter(model.toolCalls()), false,
        verdict == null ? GuardAction.NONE : GuardAction.of(verdict.reason()));
  }

  // A cancel of a JSON step interrupts its thread: the flag is cleared before
  // the registry is written, and no second interrupt comes (cancel is once).
  private static void settle(AssistantStreamSession session, boolean cancelled) {
    if (cancelled && session == null) {
      Thread.interrupted();
    }
  }

  // What the model said and the credential the turn chose for it.
  private record Called(ModelInvocationResult model, StudentKeyRouting.CredentialChoice choice) { }

  // The key of the turn is chosen once, then every call of the step carries
  // the reason it went there.
  private Called call(Admission admission, AiCallAttribution base, AssistantConversation conversation,
      AssistantStreamSession session) {
    ModelFunction function = admission.command().assistance().modelFunction();
    StudentKeyRouting.CredentialChoice choice = choose(admission, function);
    var routed = new AiCallAttribution(base.domain(), base.courseCohortId(), base.userId(), choice.routingReason());
    return new Called(AiCallScope.with(routed, () -> invoke(admission, routed, conversation, choice, session)),
        choice);
  }

  private ModelInvocationResult invoke(Admission admission, AiCallAttribution attribution,
      AssistantConversation conversation, StudentKeyRouting.CredentialChoice choice,
      AssistantStreamSession session) {
    Command command = admission.command();
    ModelFunction function = command.assistance().modelFunction();
    AssistantSettings.StepCaps caps = settings.caps(command.assistance());
    if (choice.student()) {
      return invokeWithStudentKey(admission, conversation, choice, session);
    }
    // A turn that chose the system keeps its credential, deployment and model
    // in every step.
    Supplier<ModelInvocationResult> call = () -> retryLeakedMarkup(new Retry(admission, session, caps.stepTimeout()),
        choice.pinnedSystem()
            ? timeout -> models.invokeAssistantPinned(function, conversation,
                new ModelInvocationService.StepLimits(timeout, caps.maxOutputTokens()), admission.actor(),
                new ModelInvocationService.StudentCall(choice.credentialId(), choice.deploymentId()))
            : timeout -> models.invokeAssistant(function, conversation, timeout, caps.maxOutputTokens(),
                admission.actor()));
    IndividualBudgetInvocation individual = gates.individual();
    if (individual == null || !individual.enforces(command.context().courseId())) {
      return call.get();
    }
    var request = LogicalInvocationRequest.assistant(function, admission.actor(), attribution,
        command.idempotencyKey(), admission.fingerprint());
    return individual.invoke(request, caps.stepTimeout(), List.of(function), call);
  }

  // The step and the budget its attempts share; session is null for a JSON step.
  private record Retry(Admission admission, AssistantStreamSession session, Duration budget) { }

  // The model answered with a tool call written as text that could not be read
  // (TOOL_CALL_MARKUP_UNPARSED). Nothing was executed, so the same call is made
  // once more, unless the client cancelled. The second attempt gets what is left
  // of the step timeout, not a fresh one, and is skipped (the step fails as
  // unavailable, like any other model failure) when less than MIN_RETRY_BUDGET
  // remains. A streamed step is retried only while nothing was emitted, held or
  // sent to the client: after that a second attempt would repeat or glue text.
  private ModelInvocationResult retryLeakedMarkup(Retry retry, Function<Duration, ModelInvocationResult> call) {
    long started = System.nanoTime();
    try {
      return call.apply(retry.budget());
    } catch (RuntimeException first) {
      Admission admission = retry.admission();
      if (!leakedMarkup(first) || gates.inFlight().isCancelled(admission.stepUuid())) {
        throw first;
      }
      Duration remaining = retry.budget().minusNanos(System.nanoTime() - started);
      if (remaining.compareTo(MIN_RETRY_BUDGET) < 0
          || retry.session() != null && !retry.session().canRetry()) {
        LOG.warn("event=tool_call_markup_not_retried step={} function={} remainingMs={} streamed={}",
            admission.stepId(), admission.command().assistance().modelFunction(), remaining.toMillis(),
            retry.session() != null);
        throw first;
      }
      LOG.warn("event=tool_call_markup_retry step={} function={}", admission.stepId(),
          admission.command().assistance().modelFunction());
      return call.apply(remaining);
    }
  }

  static boolean leakedMarkup(Throwable failure) {
    var visited = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<Throwable, Boolean>());
    for (Throwable cause = failure; cause != null && visited.add(cause); cause = cause.getCause()) {
      if (cause instanceof ProviderException provider && MARKUP_UNPARSED.equals(provider.code())) {
        return true;
      }
    }
    return false;
  }

  // The key of the turn: the primary or backup key of the student in a
  // practice that froze the mode and whose course still admits them, else the
  // system key.
  private StudentKeyRouting.CredentialChoice choose(Admission admission, ModelFunction function) {
    Command command = admission.command();
    var context = command.context();
    if (gates.studentKeys() == null) {
      return StudentKeyRouting.CredentialChoice.system();
    }
    return gates.studentKeys().choose(new StudentKeyRouting.ChoiceRequest(admission.organization(),
        AiCallDomain.ASSISTANT, command.assistance(), function, context.studentId(), context.attemptId(),
        context.courseId(),
        context.attemptMode(), context.studentKeyMode(), context.turnId()));
  }

  // The student key pays for its own call: no platform credits, no fallback to
  // the system or the backup key inside the turn. A failure goes back with its
  // reason and next source.
  private ModelInvocationResult invokeWithStudentKey(Admission admission, AssistantConversation conversation,
      StudentKeyRouting.CredentialChoice choice, AssistantStreamSession session) {
    Command command = admission.command();
    ModelFunction function = command.assistance().modelFunction();
    AssistantSettings.StepCaps caps = settings.caps(command.assistance());
    ModelInvocationResult result;
    try {
      var turn = new GatewayTargetRevision.StudentTurn(command.context().attemptMode(),
          command.context().attemptId(), gates.studentKeys().pinnedAttemptId(choice).orElse(null));
      result = GatewayTargetRevision.StudentTurn.with(turn, () -> retryLeakedMarkup(
          new Retry(admission, session, caps.stepTimeout()),
          timeout -> models.invokeAssistantWithStudentKey(function,
              conversation, new ModelInvocationService.StepLimits(timeout, caps.maxOutputTokens()),
              admission.actor(),
              new ModelInvocationService.StudentCall(choice.credentialId(), choice.deploymentId()))));
    } catch (RuntimeException failure) {
      throw keyFailure(admission, choice, failure);
    }
    gates.studentKeys().succeeded(choice);
    return result.withCredentialScope(StudentKeyRouting.Scope.STUDENT.name());
  }

  // Only a failure of the provider is reported against the key. A rejection of
  // the gate, a cancel, a budget or deadline limit, the output guardrail or an
  // internal error is not the key's fault: the key and its failure streak stay
  // untouched and the step fails as it would without a key of the student.
  private RuntimeException keyFailure(Admission admission, StudentKeyRouting.CredentialChoice choice,
      RuntimeException failure) {
    if (gates.inFlight().isCancelled(admission.stepUuid()) || failure instanceof FunctionGateException
        || !StudentKeyRouting.providerFault(failure)) {
      return failure;
    }
    return gates.studentKeys().failed(choice, failure);
  }

  private ToolCallPolicy policy(Command command) {
    return new ToolCallPolicy(command.assistance(), command.tools(), settings.caps(command.assistance()).maxToolCalls());
  }

  // The label is always returned; asking for the solution only stops the
  // step at the socratic level.
  private static boolean blocks(TutorIntentClassifier.Classification classification,
      Assistance assistance) {
    if (!classification.blocks()) {
      return false;
    }
    return classification.intent() != TutorIntent.ASKS_SOLUTION || assistance == Assistance.SOCRATIC_TUTOR;
  }

  private static RuntimeException unavailable(RuntimeException failure) {
    if (failure instanceof CodedException coded) {
      return coded;
    }
    LOG.warn("Assistant step failed [type={}]", failure.getClass().getSimpleName());
    return CatalogCodes.unavailable("El asistente no está disponible en este momento", "llm-provider",
        failure);
  }
}

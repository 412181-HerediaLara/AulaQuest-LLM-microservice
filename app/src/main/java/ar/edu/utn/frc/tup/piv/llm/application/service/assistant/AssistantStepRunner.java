package ar.edu.utn.frc.tup.piv.llm.application.service.assistant;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.functiongate.FunctionGate;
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
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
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
  /** Routing reason of the calls that use no key of the student. */
  private static final String ROUTING_ORG = "ORG";

  /** models. */
  private final ModelInvocationService models;
  /** settings. */
  private final AssistantSettings settings;
  /** Gates: classifier, individual budget and running steps. */
  private final AssistantStepService.Gates gates;
  /** Quota and registry of the steps. */
  private final AssistantStepLedger ledger;
  /** prompts. */
  private final AssistancePromptCatalog prompts = new AssistancePromptCatalog();

  /** @param modelsParam model gateway
   * @param settingsParam limits
   * @param gatesParam classifier, budget and running steps
   * @param ledgerParam quota and registry */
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
      Result result = answer(admission, session);
      if (AssistantStepService.FINISH_CANCELLED.equals(result.finishReason())
          && !AssistantResults.delivered(result)) {
        ledger.giveBack(command, admission.day());
      }
      return result;
    } catch (RuntimeException failure) {
      ledger.giveBack(command, admission.day());
      throw failure;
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
      Called called = AiCallScope.with(attribution, () -> call(admission, attribution, sent));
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
  private Called call(Admission admission, AiCallAttribution base, AssistantConversation conversation) {
    ModelFunction function = admission.command().assistance().modelFunction();
    StudentKeyRouting.CredentialChoice choice = choose(admission, function);
    var routed = new AiCallAttribution(base.domain(), base.courseCohortId(), base.userId(), choice.routingReason());
    return new Called(AiCallScope.with(routed, () -> invoke(admission, routed, conversation, choice)), choice);
  }

  private ModelInvocationResult invoke(Admission admission, AiCallAttribution attribution,
      AssistantConversation conversation, StudentKeyRouting.CredentialChoice choice) {
    Command command = admission.command();
    ModelFunction function = command.assistance().modelFunction();
    AssistantSettings.StepCaps caps = settings.caps(command.assistance());
    if (choice.student()) {
      return invokeWithStudentKey(admission, conversation, choice);
    }
    // A turn that chose the system keeps its credential, deployment and model
    // in every step.
    Supplier<ModelInvocationResult> call = choice.pinnedSystem()
        ? () -> models.invokeAssistantPinned(function, conversation,
            new ModelInvocationService.StepLimits(caps.stepTimeout(), caps.maxOutputTokens()), admission.actor(),
            new ModelInvocationService.StudentCall(choice.credentialId(), choice.deploymentId()))
        : () -> models.invokeAssistant(function, conversation, caps.stepTimeout(), caps.maxOutputTokens(),
            admission.actor());
    IndividualBudgetInvocation individual = gates.individual();
    if (individual == null || !individual.enforces(command.context().courseId())) {
      return call.get();
    }
    var request = LogicalInvocationRequest.assistant(function, admission.actor(), attribution,
        command.idempotencyKey(), admission.fingerprint());
    return individual.invoke(request, caps.stepTimeout(), List.of(function), call);
  }

  // The key of the turn: the primary or backup key of the student in a
  // practice that froze the mode and whose course still admits them, else the
  // system key.
  private StudentKeyRouting.CredentialChoice choose(Admission admission, ModelFunction function) {
    Command command = admission.command();
    var context = command.context();
    if (gates.studentKeys() == null || teacherKeyOnly(admission, function)) {
      return StudentKeyRouting.CredentialChoice.system();
    }
    return gates.studentKeys().choose(new StudentKeyRouting.ChoiceRequest(admission.organization(),
        AiCallDomain.ASSISTANT, command.assistance(), function, context.studentId(), context.attemptId(),
        context.courseId(),
        context.attemptMode(), context.studentKeyMode(), context.turnId()));
  }

  // Under TEACHER_KEY_ONLY the step was admitted by the teacher key of the
  // course: neither the student key nor a system credential pinned for the
  // turn may answer it, so the call goes through the policy, which uses the
  // teacher key and falls back to the organization only when it allows it.
  private boolean teacherKeyOnly(Admission admission, ModelFunction function) {
    var gate = gates.functionGate();
    var decision = gate == null ? null : gate.inspect(new FunctionGate.Request(function, admission.organization(),
        admission.command().context().courseId(), AiCallDomain.ASSISTANT, FunctionGate.Source.SYSTEM));
    return decision != null && decision.reason() == FunctionGate.Reason.FUNCTION_TEACHER_KEY_ONLY;
  }

  // The student key pays for its own call: no platform credits, no fallback to
  // the system or the backup key inside the turn. A failure goes back with its
  // reason and next source.
  private ModelInvocationResult invokeWithStudentKey(Admission admission, AssistantConversation conversation,
      StudentKeyRouting.CredentialChoice choice) {
    Command command = admission.command();
    ModelFunction function = command.assistance().modelFunction();
    AssistantSettings.StepCaps caps = settings.caps(command.assistance());
    ModelInvocationResult result;
    try {
      var turn = new GatewayTargetRevision.StudentTurn(command.context().attemptMode(),
          command.context().attemptId(), gates.studentKeys().pinnedAttemptId(choice).orElse(null));
      result = GatewayTargetRevision.StudentTurn.with(turn, () -> models.invokeAssistantWithStudentKey(function,
          conversation, new ModelInvocationService.StepLimits(caps.stepTimeout(), caps.maxOutputTokens()),
          admission.actor(),
          new ModelInvocationService.StudentCall(choice.credentialId(), choice.deploymentId())));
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

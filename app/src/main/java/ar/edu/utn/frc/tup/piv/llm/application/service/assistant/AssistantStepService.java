package ar.edu.utn.frc.tup.piv.llm.application.service.assistant;

import ar.edu.utn.frc.tup.piv.llm.application.functiongate.FunctionGate;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AssistantRegistryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.VerificationIdempotencyPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.StudentKeyRouting;
import ar.edu.utn.frc.tup.piv.llm.application.service.TutorIntentClassifier;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.IndividualBudgetInvocation;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.SkippedKey;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.Assistance;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CodeFragments;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.InputGuard;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ChatMessage;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ToolCall;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ToolDefinition;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;

/** {@code POST /assistant/steps}: one step of the levelled assistant. It
 * reuses the tutor pipeline (idempotency, input guard, quota, classifier,
 * budget, the TUTOR chain under the {@code assistant} domain) and the output
 * filter of the level. The registry keeps hashes and sizes only. */
@Service
public class AssistantStepService {
  /** Operation name for idempotency. */
  static final String OPERATION = "assistant.step";
  /** Prefix of the public step id. */
  static final String STEP_PREFIX = "step_";
  /** Finish reason of a plain answer. */
  public static final String FINISH_STOP = "stop";
  /** Finish reason of an answer cut by the token cap. */
  public static final String FINISH_LENGTH = "length";
  /** Finish reason of an answer that asks for tools. */
  public static final String FINISH_TOOL_CALLS = "tool_calls";
  /** Finish reason of an answer stopped by a filter. */
  public static final String FINISH_CONTENT_FILTER = "content_filter";
  /** Finish reason of a cancelled step. */
  public static final String FINISH_CANCELLED = "cancelled";
  /** Finish reason recorded for a step that failed. */
  static final String FINISH_ERROR = "error";
  /** Time the intent classifier may take. */
  private static final Duration CLASSIFIER_BUDGET = Duration.ofSeconds(3);
  /** Characters of the message the classifier looks at. */
  private static final int CLASSIFIER_CHARS = 2000;
  /** Routing reason of the classifier call, which runs on the platform key. */
  private static final String ROUTING_ORG = "ORG";
  /** What a step without classifier reports. */
  static final TutorIntentClassifier.Classification UNCLASSIFIED =
      new TutorIntentClassifier.Classification(null, null, 0L, null);
  /** Hex digits of the id after the prefix. */
  private static final int HEX_ID_LENGTH = 32;

  /** idempotency. */
  private final VerificationIdempotencyPort idempotency;
  /** mapper. */
  private final ObjectMapper mapper;
  /** settings. */
  private final AssistantSettings settings;
  /** in flight. */
  private final AssistantInFlight inFlight;
  /** organizations. */
  private final OrganizationScopeContext organizations;
  /** Quota and registry of the steps. */
  private final AssistantStepLedger ledger;
  /** Runs an admitted step. */
  private final AssistantStepRunner runner;
  /** input guard. */
  private final InputGuard inputGuard = new InputGuard();
  /** Registry, to add up the tokens of an attempt and level. */
  private final AssistantRegistryPort registry;
  /** Intent classifier, may be {@code null}. */
  private final TutorIntentClassifier classifier;
  /** Function gate, may be {@code null}. */
  private final FunctionGate functionGate;

  /** Storage the step relies on.
   * @param registry quota and step registry
   * @param idempotency idempotency store
   * @param mapper JSON mapper for the stored answer */
  @Component
  public record Ports(AssistantRegistryPort registry, VerificationIdempotencyPort idempotency,
      ObjectMapper mapper) { }

  /** Gates a step passes through.
   * @param classifier intent classifier
   * @param individual individual budget, may be {@code null}
   * @param inFlight running steps
   * @param studentKeys choice of the student's own key, may be {@code null}
   * @param functionGate admission of the function, may be {@code null} */
  @Component
  public record Gates(TutorIntentClassifier classifier, IndividualBudgetInvocation individual,
      AssistantInFlight inFlight, StudentKeyRouting studentKeys, FunctionGate functionGate) {
    /** Canonical constructor Spring wires. */
    @org.springframework.beans.factory.annotation.Autowired
    public Gates { }

    /** Gates without the function gate.
     * @param classifierParam intent classifier
     * @param individualParam individual budget, may be {@code null}
     * @param inFlightParam running steps
     * @param studentKeysParam choice of the student's own key, may be {@code null} */
    public Gates(TutorIntentClassifier classifierParam, IndividualBudgetInvocation individualParam,
        AssistantInFlight inFlightParam, StudentKeyRouting studentKeysParam) {
      this(classifierParam, individualParam, inFlightParam, studentKeysParam, null);
    }

    /** Gates without the student's own key: every step uses the system key.
     * @param classifierParam intent classifier
     * @param individualParam individual budget, may be {@code null}
     * @param inFlightParam running steps */
    public Gates(TutorIntentClassifier classifierParam, IndividualBudgetInvocation individualParam,
        AssistantInFlight inFlightParam) {
      this(classifierParam, individualParam, inFlightParam, null);
    }
  }

  /** @param modelsParam model gateway
   * @param portsParam storage
   * @param gatesParam classifier, budget and running steps
   * @param settingsParam limits
   * @param organizationsParam organization of the caller
   * @param clockParam clock */
  public AssistantStepService(ModelInvocationService modelsParam, Ports portsParam, Gates gatesParam,
      AssistantSettings settingsParam, OrganizationScopeContext organizationsParam, Clock clockParam) {
    this.idempotency = portsParam.idempotency();
    this.mapper = portsParam.mapper();
    this.settings = settingsParam;
    this.inFlight = gatesParam.inFlight();
    this.registry = portsParam.registry();
    this.classifier = gatesParam.classifier();
    this.functionGate = gatesParam.functionGate();
    this.organizations = organizationsParam;
    this.ledger = new AssistantStepLedger(portsParam.registry(), settingsParam, clockParam);
    this.runner = new AssistantStepRunner(modelsParam, settingsParam, gatesParam, ledger);
  }

  // What the caller asks for. `//` and not Javadoc: one @param per component
  // would pass the 6-line cap of PMD CommentSize. Components: key of the step
  // (made by the client), level (frozen per attempt), conversation with roles
  // (system messages are extra client notes), tools already filtered by
  // policy, reference solution (only for leak detection, never sent to the
  // provider), attempt context, and language of fixed notices (es, en, pt).
  public record Command(UUID idempotencyKey, Assistance assistance, List<ChatMessage> messages,
      List<ToolDefinition> tools, String expectedSolution, AttemptContext context,
      String responseLanguage) { }

  /** Context of the attempt.
   * @param attemptId attempt
   * @param studentId student
   * @param courseId course cohort, may be {@code null}
   * @param attemptMode PRACTICE or ASSESSMENT
   * @param programmingLanguage language of the challenge
   * @param turnId turn of the assistant the step belongs to, may be {@code null}
   * @param studentKeyMode mode the practice froze: SYSTEM_ONLY, STUDENT_THEN_SYSTEM or STUDENT_ONLY
   * @param tokenCap token cap of the level in this attempt, {@code null} for none */
  public record AttemptContext(UUID attemptId, UUID studentId, UUID courseId, String attemptMode,
      String programmingLanguage, String turnId, String studentKeyMode, Long tokenCap) {
    /** Context without a token cap.
     * @param attemptIdParam attempt
     * @param studentIdParam student
     * @param courseIdParam course cohort, may be {@code null}
     * @param attemptModeParam PRACTICE or ASSESSMENT
     * @param programmingLanguageParam language of the challenge
     * @param turnIdParam turn of the assistant, may be {@code null}
     * @param studentKeyModeParam mode the practice froze */
    public AttemptContext(UUID attemptIdParam, UUID studentIdParam, UUID courseIdParam, String attemptModeParam,
        String programmingLanguageParam, String turnIdParam, String studentKeyModeParam) {
      this(attemptIdParam, studentIdParam, courseIdParam, attemptModeParam, programmingLanguageParam, turnIdParam,
          studentKeyModeParam, null);
    }

    /** Context of an attempt that does not offer the student's own key.
     * @param attemptIdParam attempt
     * @param studentIdParam student
     * @param courseIdParam course cohort, may be {@code null}
     * @param attemptModeParam PRACTICE or ASSESSMENT
     * @param programmingLanguageParam language of the challenge */
    public AttemptContext(UUID attemptIdParam, UUID studentIdParam, UUID courseIdParam, String attemptModeParam,
        String programmingLanguageParam) {
      this(attemptIdParam, studentIdParam, courseIdParam, attemptModeParam, programmingLanguageParam, null, null);
    }
  }

  // Usage of a step: input and output tokens, elapsed time, provider key,
  // model id and input tokens served from the provider's prompt cache (null
  // when the provider does not report it) and scope of the key (SYSTEM, COURSE
  // or STUDENT; null when no model was called).
  public record Usage(int promptTokens, int completionTokens, long latencyMs, String provider,
      String model, Integer cachedTokens, String credentialScope, int classifierPromptTokens,
      int classifierCompletionTokens) {
    /** Compatibility constructor. */
    public Usage(int promptTokens, int completionTokens, long latencyMs, String provider,
        String model, Integer cachedTokens, String credentialScope) {
      this(promptTokens, completionTokens, latencyMs, provider, model, cachedTokens, credentialScope, 0, 0);
    }
    /** Usage without the scope of the key.
     * @param promptTokensParam input tokens
     * @param completionTokensParam output tokens
     * @param latencyMsParam elapsed time
     * @param providerParam provider key
     * @param modelParam model id
     * @param cachedTokensParam input tokens served from the cache, or {@code null} */
    public Usage(int promptTokensParam, int completionTokensParam, long latencyMsParam,
        String providerParam, String modelParam, Integer cachedTokensParam) {
      this(promptTokensParam, completionTokensParam, latencyMsParam, providerParam, modelParam, cachedTokensParam,
          null);
    }

    /** Usage without cache information.
     * @param promptTokensParam input tokens
     * @param completionTokensParam output tokens
     * @param latencyMsParam elapsed time
     * @param providerParam provider key
     * @param modelParam model id */
    public Usage(int promptTokensParam, int completionTokensParam, long latencyMsParam,
        String providerParam, String modelParam) {
      this(promptTokensParam, completionTokensParam, latencyMsParam, providerParam, modelParam, null);
    }
  }

  // The answer of a step: public step id, text for the student (after the
  // output filter), fingerprints of the code blocks handed over, tools the
  // caller may run, intent label, finish reason (stop, length, tool_calls,
  // content_filter or cancelled), usage and the keys of the student skipped at the start of the turn.
  public record Result(String stepId, String content, List<CodeFragments.Fragment> codeFragments,
      List<ToolCall> toolCalls, String intentLabel, String finishReason, Usage usage,
      List<SkippedKey> skippedKeys) {
    /** Keeps the list of skipped keys defensive; an old stored answer has none. */
    public Result {
      skippedKeys = skippedKeys == null ? List.of() : List.copyOf(skippedKeys);
    }

    /** Answer of a step that skipped no key.
     * @param stepIdParam public step id
     * @param contentParam text for the student
     * @param codeFragmentsParam fingerprints of the code blocks
     * @param toolCallsParam tools the caller may run
     * @param intentLabelParam intent label
     * @param finishReasonParam why the step ended
     * @param usageParam usage */
    public Result(String stepIdParam, String contentParam, List<CodeFragments.Fragment> codeFragmentsParam,
        List<ToolCall> toolCallsParam, String intentLabelParam, String finishReasonParam, Usage usageParam) {
      this(stepIdParam, contentParam, codeFragmentsParam, toolCallsParam, intentLabelParam, finishReasonParam,
          usageParam, List.of());
    }
  }

  /** Receives a streamed step. All it gets already passed the filter. */
  public interface Events {
    /** @param stepId public id of the step, before the model is called */
    void started(String stepId);

    /** @param text next piece of filtered text */
    void textDelta(String text);

    /** @param call a complete tool call the caller may run */
    void toolCall(ToolCall call);
  }

  // A request that passed validation, idempotency and the quota, which
  // stream(Admission, Events) runs: request, caller, hash of the request,
  // internal step id, organization of the caller, quota day (null when not
  // counted), answer known without the model (replay or refusal, else null),
  // whether that answer is a replay (not stored again), whether the client
  // went away and what the classifier said when the step began a turn.
  public record Admission(Command command, CallerIdentity actor, String fingerprint, UUID stepUuid,
      UUID organization, LocalDate day, Result ready, boolean replayed, AtomicBoolean abandoned,
      TutorIntentClassifier.Classification classification) {
    /** Admission that did not classify.
     * @param commandParam request
     * @param actorParam caller
     * @param fingerprintParam hash of the request
     * @param stepUuidParam internal step id
     * @param organizationParam organization of the caller
     * @param dayParam quota day, may be {@code null}
     * @param readyParam answer known without the model, may be {@code null}
     * @param replayedParam whether that answer is a replay
     * @param abandonedParam whether the client went away */
    public Admission(Command commandParam, CallerIdentity actorParam, String fingerprintParam, UUID stepUuidParam,
        UUID organizationParam, LocalDate dayParam, Result readyParam, boolean replayedParam,
        AtomicBoolean abandonedParam) {
      this(commandParam, actorParam, fingerprintParam, stepUuidParam, organizationParam, dayParam, readyParam,
          replayedParam, abandonedParam, UNCLASSIFIED);
    }

    /** @return the public id of the step */
    public String stepId() {
      return publicId(stepUuid);
    }
  }

  private static Admission admission(Command command, CallerIdentity actor, String fingerprint,
      UUID organization, LocalDate day, Result ready, boolean replayed) {
    return admission(command, actor, fingerprint, organization, day, ready, replayed, UNCLASSIFIED);
  }

  private static Admission admission(Command command, CallerIdentity actor, String fingerprint,
      UUID organization, LocalDate day, Result ready, boolean replayed,
      TutorIntentClassifier.Classification classification) {
    return new Admission(command, actor, fingerprint, UUID.randomUUID(), organization, day, ready, replayed,
        new AtomicBoolean(), classification);
  }

  /** Runs one step.
   * @param command request
   * @param actor authenticated caller
   * @return the answer */
  public Result step(Command command, CallerIdentity actor) {
    return step(command, actor, id -> { });
  }

  /** Runs one step and tells the step id as soon as it can be cancelled.
   * @param command request
   * @param actor authenticated caller
   * @param onStarted receives the public step id before the model is called
   * @return the answer */
  public Result step(Command command, CallerIdentity actor, Consumer<String> onStarted) {
    return execute(admit(command, actor), onStarted, null);
  }

  /** Validates the request, checks its key and counts the quota, before any
   * byte of a stream goes out, so these failures are plain HTTP answers.
   * @param command request
   * @param actor authenticated caller
   * @return the admitted step */
  public Admission admit(Command command, CallerIdentity actor) {
    AssistantRequests.validate(command, settings);
    String fingerprint = AssistantRequests.fingerprint(command);
    UUID organization = organizations.organizationId().orElse(null);
    var replay = idempotency.replay(OPERATION, actor, command.idempotencyKey(), fingerprint);
    if (replay.isPresent()) {
      return admission(command, actor, fingerprint, organization, null, parse(replay.get()), true);
    }
    LocalDate day = null;
    try {
      requireFunction(command, organization);
      boolean startsTurn = AssistantRequests.startsNewTurn(command.messages());
      if (startsTurn) {
        requireTokensLeft(command);
      }
      String lastUser = AssistantRequests.lastUserText(command.messages());
      boolean evasion = command.assistance() == Assistance.SOCRATIC_TUTOR
          ? inputGuard.isJailbreak(lastUser) : inputGuard.hasInstructionEvasion(lastUser);
      if (evasion) {
        Result refusal = AssistantResults.refused(null, InputGuard.safeRedirect(command.responseLanguage()),
            IntentLabels.OTHER);
        return admission(command, actor, fingerprint, organization, null, refusal, false);
      }
      LocalDate today = ledger.today();
      ledger.consume(command, today);
      day = today;
      var classification = startsTurn ? classify(command, lastUser) : UNCLASSIFIED;
      if (classifierCuts(command, classification)) {
        recordCutStep(command, fingerprint, classification);
        throw new ClassifierUnavailableException();
      }
      return admission(command, actor, fingerprint, organization, day, null, false, classification);
    } catch (RuntimeException failure) {
      if (day != null) {
        ledger.giveBack(command, day);
      }
      idempotency.release(OPERATION, actor, command.idempotencyKey());
      throw failure;
    }
  }

  // The function must answer for this level; the key is not known yet, so the
  // check is the one of the platform key, which also closes TEACHER_KEY_ONLY.
  private void requireFunction(Command command, UUID organization) {
    if (functionGate != null) {
      functionGate.require(new FunctionGate.Request(command.assistance().modelFunction(), organization,
          command.context().courseId(), AiCallDomain.ASSISTANT, FunctionGate.Source.SYSTEM));
    }
  }

  // A turn that begins when the attempt already used the cap of the level is refused;
  // the steps that continue a turn are never cut.
  private void requireTokensLeft(Command command) {
    Long cap = command.context().tokenCap();
    if (cap == null) {
      return;
    }
    long used = registry.usedTokens(command.context().attemptId(), command.assistance());
    if (used >= cap) {
      throw new AssistantTokenCapException(used, cap, command.assistance().name());
    }
  }

  private TutorIntentClassifier.Classification classify(Command command, String lastUser) {
    TutorIntentClassifier intent = classifier == null ? TutorIntentClassifier.disabled() : classifier;
    if (!intent.isEnabled() || lastUser.isBlank()) {
      return UNCLASSIFIED;
    }
    String text = lastUser.length() > CLASSIFIER_CHARS ? lastUser.substring(0, CLASSIFIER_CHARS) : lastUser;
    Duration stepTimeout = settings.caps(command.assistance()).stepTimeout();
    Duration budget = stepTimeout.compareTo(CLASSIFIER_BUDGET) < 0 ? stepTimeout : CLASSIFIER_BUDGET;
    var attribution = new AiCallAttribution(AiCallDomain.ASSISTANT, command.context().courseId(),
        command.context().studentId(), ROUTING_ORG);
    return AiCallScope.with(attribution, () -> intent.classify(text, budget));
  }

  // The socratic level does not answer without its classifier; the other levels go on unclassified.
  private static boolean classifierCuts(Command command, TutorIntentClassifier.Classification classification) {
    return command.assistance() == Assistance.SOCRATIC_TUTOR && switch (classification.outcome()) {
      case BUDGET, UNAVAILABLE, TIMEOUT -> true;
      default -> false;
    };
  }

  // The step cut by the classifier is kept as FAILED with the tokens the classifier spent,
  // so they count in the cap of the attempt and the level; a retry with the same key reuses the row.
  private void recordCutStep(Command command, String fingerprint,
      TutorIntentClassifier.Classification classification) {
    UUID stepId = UUID.randomUUID();
    ledger.start(command, stepId, fingerprint);
    registry.stepEnded(stepId, new AssistantRegistryPort.StepEnd("FAILED", IntentLabels.OTHER, null,
        CodeFragments.hash(""), 0, 0, new AssistantRegistryPort.Usage(null, null, null, 1L, null, null,
        classification.promptTokens(), classification.completionTokens()), null, List.of()));
  }

  /** Runs an admitted step streamed from the provider: prose by checked lines,
   * a code block once closed and reviewed, tool calls as they complete.
   * What was not streamed live (refusal, replay) the caller sends itself.
   * @param admission the admitted step
   * @param events receives what is released while the step runs
   * @return the final answer */
  public Result stream(Admission admission, Events events) {
    return execute(admission, events::started, events);
  }

  /** Admits and streams one step.
   * @param command request
   * @param actor authenticated caller
   * @param events receives what is released while the step runs
   * @return the final answer */
  public Result stream(Command command, CallerIdentity actor, Events events) {
    return stream(admit(command, actor), events);
  }

  /** The client of a streamed step went away: the step stops like a cancel.
   * @param admission the admitted step */
  public void abandon(Admission admission) {
    admission.abandoned().set(true);
    inFlight.cancel(admission.stepUuid(), admission.organization());
  }

  /** @param publicId id as the client sends it
   * @return the internal id, or {@code null} when it is not a step id */
  public static UUID parseStepId(String publicId) {
    if (publicId == null || !publicId.startsWith(STEP_PREFIX)
        || publicId.length() != STEP_PREFIX.length() + HEX_ID_LENGTH) {
      return null;
    }
    String hex = publicId.substring(STEP_PREFIX.length());
    try {
      return UUID.fromString(hex.replaceFirst(
          "(\\p{XDigit}{8})(\\p{XDigit}{4})(\\p{XDigit}{4})(\\p{XDigit}{4})(\\p{XDigit}+)",
          "$1-$2-$3-$4-$5"));
    } catch (IllegalArgumentException invalid) {
      return null;
    }
  }

  /** @param stepId internal id
   * @return the id the client sees */
  public static String publicId(UUID stepId) {
    return STEP_PREFIX + stepId.toString().replace("-", "");
  }

  /** Cancels a running step.
   * @param publicStepId id as the client sends it
   * @return whether a running step of this organization was signalled */
  public boolean cancel(String publicStepId) {
    UUID id = parseStepId(publicStepId);
    UUID organization = organizations.organizationId().orElse(null);
    return id != null && organization != null && inFlight.cancel(id, organization);
  }

  private Result execute(Admission admission, Consumer<String> onStarted, Events live) {
    if (admission.replayed()) {
      return admission.ready();
    }
    Command command = admission.command();
    try {
      Result result = admission.ready() != null
          ? AssistantResults.withId(admission.ready(), admission.stepId())
          : runner.run(admission, onStarted, live);
      if (FINISH_CANCELLED.equals(result.finishReason())) {
        // A cancelled step is never the answer of its key: a retry runs again.
        idempotency.release(OPERATION, admission.actor(), command.idempotencyKey());
      } else {
        idempotency.complete(OPERATION, admission.actor(), command.idempotencyKey(), admission.stepUuid(),
            mapper.valueToTree(result));
      }
      return result;
    } catch (RuntimeException failure) {
      idempotency.release(OPERATION, admission.actor(), command.idempotencyKey());
      throw failure;
    }
  }

  private Result parse(JsonNode node) {
    try {
      return mapper.treeToValue(node, Result.class);
    } catch (JsonProcessingException exception) {
      throw new IllegalStateException("No se pudo leer la respuesta idempotente del asistente", exception);
    }
  }
}

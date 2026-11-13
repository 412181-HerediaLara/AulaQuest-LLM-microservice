package ar.edu.utn.frc.tup.piv.llm.application.service.assistant;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.AssistantRegistryPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.QuotaExceededException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CodeFragments;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Locale;
import java.util.UUID;

/** Daily quota and registry of the steps: hashes and sizes, never text. */
final class AssistantStepLedger {
  /** Seconds in a day, for the retry hint of an exhausted quota. */
  private static final long SECONDS_PER_DAY = 86_400L;
  /** Nanoseconds in a millisecond. */
  private static final long NANOS_PER_MILLI = 1_000_000L;

  /** registry. */
  private final AssistantRegistryPort registry;
  /** settings. */
  private final AssistantSettings settings;
  /** clock. */
  private final Clock clock;

  /** @param registryParam quota and step registry
   * @param settingsParam caps of every level
   * @param clockParam clock of the quota day */
  AssistantStepLedger(AssistantRegistryPort registryParam, AssistantSettings settingsParam,
      Clock clockParam) {
    this.registry = registryParam;
    this.settings = settingsParam;
    this.clock = clockParam;
  }

  /** @return the quota day, in UTC */
  LocalDate today() {
    return LocalDate.now(clock.withZone(ZoneOffset.UTC));
  }

  /** @param command request
   * @param day quota day
   * @throws QuotaExceededException when the student reached the daily cap */
  void consume(AssistantStepService.Command command, LocalDate day) {
    int cap = switch (command.assistance()) {
      case ASSISTED -> settings.assistedDailySteps();
      case AGENT -> settings.agentDailySteps();
      case SOCRATIC_TUTOR -> settings.socraticDailySteps();
    };
    var student = command.context().studentId();
    if (!registry.tryConsume(student, command.assistance(), day, cap)) {
      long untilMidnight = SECONDS_PER_DAY
          - clock.instant().atZone(ZoneOffset.UTC).toLocalTime().toSecondOfDay();
      String level = command.assistance().name().toLowerCase(Locale.ROOT);
      throw new QuotaExceededException("assistant." + level, untilMidnight,
          "Cuota diaria del asistente alcanzada (" + cap + " pasos)");
    }
  }

  /** @param command request whose counted step gives nothing to the student
   * @param day quota day */
  void giveBack(AssistantStepService.Command command, LocalDate day) {
    registry.release(command.context().studentId(), command.assistance(), day);
  }

  /** A request continues a turn only when it carries a tool result and the
   * latest turn really ended asking for tool calls; anything else opens a turn.
   * @param command request
   * @return whether the request opens a turn */
  boolean startsNewTurn(AssistantStepService.Command command) {
    return AssistantRequests.startsNewTurn(command.messages()) || !registry.continuesOpenTurn(owner(command));
  }

  private static AssistantRegistryPort.TurnOwner owner(AssistantStepService.Command command) {
    var context = command.context();
    return new AssistantRegistryPort.TurnOwner(context.attemptId(), context.studentId(), context.courseId(),
        command.assistance());
  }

  /** Records the start of the step in its turn, in one transaction.
   * @param command request
   * @param stepId step
   * @param fingerprint hash of the request */
  void start(AssistantStepService.Command command, UUID stepId, String fingerprint) {
    registry.startStep(owner(command), startsNewTurn(command),
        new AssistantRegistryPort.StepStart(stepId, command.idempotencyKey(), fingerprint,
            AssistantRequests.bytes(command)));
  }

  /** @param stepId step
   * @param status COMPLETED, CANCELLED or FAILED
   * @param result what the student got
   * @param promptVersion prompt version, may be {@code null}
   * @param started {@link System#nanoTime()} at the start */
  void end(UUID stepId, String status, AssistantStepService.Result result, String promptVersion,
      long started) {
    var usage = result.usage();
    var tools = result.toolCalls().stream().map(call -> new AssistantRegistryPort.ToolCallRow(call.id(),
        call.name(), CodeFragments.hash(call.argumentsJson()),
        call.argumentsJson().getBytes(StandardCharsets.UTF_8).length)).toList();
    String content = result.content();
    long latency = Math.max(1L, (System.nanoTime() - started) / NANOS_PER_MILLI);
    registry.stepEnded(stepId, new AssistantRegistryPort.StepEnd(status, result.intentLabel(),
        result.finishReason(), CodeFragments.hash(content), content.getBytes(StandardCharsets.UTF_8).length,
        result.codeFragments().size(), new AssistantRegistryPort.Usage(usage.promptTokens(),
            usage.completionTokens(), usage.cachedTokens(), latency, usage.provider(), usage.model(),
            usage.classifierPromptTokens(), usage.classifierCompletionTokens()),
        promptVersion, tools, result.guardAction()));
  }
}

package ar.edu.utn.frc.tup.piv.llm.application.service.teacherrules;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseEvaluatorRulesPort.FrozenRule;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.TeacherRuleProposalPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.TeacherRuleProposalPort.Request;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.TeacherRuleStore;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.TeacherRuleStore.Decision;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.TeacherRuleStore.DecisionCommand;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.TeacherRuleStore.Rule;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.TeacherRuleStore.SourceCase;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluatorTranscriptScreen;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EvaluatorTranscriptBudget;
import ar.edu.utn.frc.tup.piv.llm.domain.teacherrules.RuleTextGuard;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;

/** Orchestrates teacher-approved course rules and case references. */
@Service
public class TeacherRuleService {
  /** HTTP status for invalid input. */
  private static final int BAD_REQUEST = 400;
  /** HTTP status for a conflicting decision. */
  private static final int CONFLICT = 409;
  /** HTTP status for a failed copilot dependency. */
  private static final int SERVICE_UNAVAILABLE = 503;
  /** Code for malformed or unsafe input. */
  private static final String VALIDATION_ERROR = "VALIDATION_ERROR";
  /** Rule state approved by the teacher. */
  private static final String APPROVED = "APPROVED";
  /** Rule state awaiting the teacher. */
  private static final String PROPOSED = "PROPOSED";
  /** Rule decision approving a proposal. */
  private static final String APPROVE_ACTION = "APPROVE";
  /** Rule decision retiring an approved rule. */
  private static final String RETIRE = "RETIRE";
  /** Rule decision rejecting a proposal. */
  private static final String REJECT = "REJECT";
  /** Store for course rules. */
  private final TeacherRuleStore rules;
  /** Copilot proposal and contradiction check. */
  private final TeacherRuleProposalPort copilot;
  /** Course policy for copilot calls. */
  private final CourseAiGuard aiGuard;
  /** Maximum approved rules. */
  private final int maxActiveRules;
  /** Transcript budget shared with the evaluator. */
  private final int transcriptLimit;
  /** Short write transactions, opened only after the copilot answered. */
  private final TransactionOperations transactions;

  /** @param rulesParam rule store
   * @param copilotParam copilot gateway port
   * @param aiGuardParam course AI policy
   * @param limitParam maximum approved rules
   * @param transcriptLimitParam evaluator transcript budget
   * @param transactionsParam transaction boundary for the writes */
  public TeacherRuleService(TeacherRuleStore rulesParam, TeacherRuleProposalPort copilotParam,
      CourseAiGuard aiGuardParam,
      @Value("${llm.evaluation.teacher-rules.max-active:15}") int limitParam,
      @Value("${llm.evaluation.transcript.max-chars:60000}") int transcriptLimitParam,
      TransactionOperations transactionsParam) {
    if (limitParam < 1 || transcriptLimitParam < 1) {
      throw new IllegalArgumentException("Invalid teacher rule limits");
    }
    rules = rulesParam;
    copilot = copilotParam;
    aiGuard = aiGuardParam;
    maxActiveRules = limitParam;
    transcriptLimit = transcriptLimitParam;
    transactions = transactionsParam;
  }

  /** @param scope caller scope
   * @return all rules */
  @Transactional(readOnly = true)
  public List<Rule> list(Scope scope) {
    return rules.list(scope.organization(), scope.course());
  }

  /** @param scope caller scope
   * @return current set version */
  @Transactional(readOnly = true)
  public long version(Scope scope) {
    return rules.version(scope.organization(), scope.course());
  }

  /** @return maximum number of approved rules */
  public int limit() {
    return maxActiveRules;
  }

  /** Generates a proposal from a teacher-resolved case.
   * @param scope caller scope
   * @param attempt resolved attempt
   * @return saved proposal */
  public Rule propose(Scope scope, UUID attempt) {
    // El modelo puede tardar minutos: se lo consulta sin transacción ni candado,
    // y recién después se toma el candado para releer el estado y escribir.
    var pending = pendingProposal(scope, attempt);
    if (pending.isPresent()) {
      return pending.orElseThrow();
    }
    SourceCase source = source(scope, attempt);
    List<FrozenRule> approved = rules.approvedRules(scope.organization(), scope.course());
    aiGuard.requireCalibration(scope.course(), AiCallDomain.CALIBRATION_COPILOT);
    var proposal = proposeWithCopilot(request(scope, source, approved));
    validate(proposal.criterion(), source);
    if (proposal.dimension() != null && (!proposal.dimension().matches("[a-z][a-z0-9_]{0,63}")
        || !source.scores().containsKey(proposal.dimension()))) {
      throw CodedException.withStatus(BAD_REQUEST, VALIDATION_ERROR, "Invalid rubric dimension");
    }
    return transactions.execute(status -> saveProposal(scope, attempt, proposal));
  }

  private Rule saveProposal(Scope scope, UUID attempt, TeacherRuleProposalPort.Proposal proposal) {
    rules.lock(scope.organization(), scope.course());
    // Otro pedido pudo guardar la propuesta de este intento mientras respondía.
    var pending = pendingProposal(scope, attempt);
    if (pending.isPresent()) {
      return pending.orElseThrow();
    }
    // Se releen las aprobadas: una regla retirada entretanto ya no es un conflicto.
    List<FrozenRule> conflicts = rules.approvedRules(scope.organization(), scope.course()).stream()
        .filter(rule -> proposal.conflicts().contains(rule.id())).toList();
    Rule rule = new Rule(UUID.randomUUID(), attempt, proposal.criterion().strip(), proposal.dimension(),
        PROPOSED, null, null, conflicts);
    return rules.saveProposal(scope.organization(), scope.course(), rule);
  }

  private Optional<Rule> pendingProposal(Scope scope, UUID attempt) {
    return rules.list(scope.organization(), scope.course()).stream()
        .filter(rule -> rule.attemptId().equals(attempt) && PROPOSED.equals(rule.state())).findFirst();
  }

  /** Applies a teacher decision under a course-wide transaction lock.
   * @param scope caller scope
   * @param command decision data
   * @return updated rule and rule-set version */
  public Decision decide(Scope scope, Command command) {
    if (!APPROVE_ACTION.equals(command.action())) {
      return transactions.execute(status -> decideWithoutCopilot(scope, command));
    }
    // Aprobar consulta al modelo: va antes de la transacción y del candado.
    Rule rule = proposedRule(scope, command);
    SourceCase source = source(scope, rule.attemptId());
    String criterion = command.criterion() == null ? rule.criterion() : command.criterion().strip();
    validate(criterion, source);
    List<FrozenRule> checked = rules.approvedRules(scope.organization(), scope.course());
    aiGuard.requireCalibration(scope.course(), AiCallDomain.CALIBRATION_COPILOT);
    List<UUID> conflicts = checkWithCopilot(request(scope, source, checked), criterion);
    var check = new Check(criterion, ids(checked), conflicts);
    return transactions.execute(status -> approve(scope, command, check));
  }

  private Decision decideWithoutCopilot(Scope scope, Command command) {
    rules.lock(scope.organization(), scope.course());
    Rule rule = rule(scope, command);
    if (RETIRE.equals(command.action())) {
      if (!APPROVED.equals(rule.state()) || !command.retireIds().isEmpty()) {
        throw CodedException.withStatus(BAD_REQUEST, VALIDATION_ERROR, "Only an approved rule can be retired");
      }
      return rules.decide(scope.organization(), scope.course(), rule,
          new DecisionCommand(command.action(), rule.criterion(), List.of(), scope.actor()));
    }
    requireProposed(rule);
    if (REJECT.equals(command.action())) {
      return rules.decide(scope.organization(), scope.course(), rule,
          new DecisionCommand(command.action(), rule.criterion(), List.of(), scope.actor()));
    }
    throw CodedException.withStatus(BAD_REQUEST, VALIDATION_ERROR, "Unknown decision");
  }

  private Decision approve(Scope scope, Command command, Check check) {
    rules.lock(scope.organization(), scope.course());
    // Con el candado tomado se relee todo: la regla o las aprobadas pudieron cambiar
    // mientras respondía el modelo.
    Rule rule = proposedRule(scope, command);
    List<UUID> activeIds = ids(rules.approvedRules(scope.organization(), scope.course()));
    List<UUID> conflicts = check.conflicts().stream().filter(activeIds::contains).toList();
    // Una regla aprobada entretanto no fue comparada: la respuesta ya no alcanza.
    boolean unchecked = !check.checkedIds().containsAll(activeIds);
    if (unchecked || !activeIds.containsAll(command.retireIds()) || !command.retireIds().containsAll(conflicts)
        || command.retireIds().stream().distinct().count() != command.retireIds().size()) {
      throw new CodedException("LLM_TEACHER_RULE_CONFLICT", "Resolve conflicting rules before approval",
          Map.of("conflict_rule_ids", conflicts)).withHttpStatus(CONFLICT);
    }
    if (activeIds.size() - command.retireIds().size() + 1 > maxActiveRules) {
      throw CodedException.withStatus(CONFLICT, "LLM_TEACHER_RULE_LIMIT",
          "Retire or consolidate an active rule before approval");
    }
    return rules.decide(scope.organization(), scope.course(), rule,
        new DecisionCommand(APPROVE_ACTION, check.criterion(), command.retireIds(), scope.actor()));
  }

  private Rule proposedRule(Scope scope, Command command) {
    Rule rule = rule(scope, command);
    requireProposed(rule);
    return rule;
  }

  private Rule rule(Scope scope, Command command) {
    return rules.find(scope.organization(), scope.course(), command.ruleId())
        .orElseThrow(() -> new ResourceNotFoundException("Rule not found"));
  }

  private static void requireProposed(Rule rule) {
    if (!PROPOSED.equals(rule.state())) {
      throw CodedException.withStatus(BAD_REQUEST, VALIDATION_ERROR, "Only a proposed rule can be decided");
    }
  }

  private static List<UUID> ids(List<FrozenRule> approved) {
    return approved.stream().map(FrozenRule::id).toList();
  }

  private TeacherRuleProposalPort.Proposal proposeWithCopilot(Request request) {
    try {
      return AiCallScope.withCalibrationAuthoring(() -> copilot.propose(request));
    } catch (RuntimeException exception) {
      throw copilotFailure(exception);
    }
  }

  private List<UUID> checkWithCopilot(Request request, String criterion) {
    try {
      return AiCallScope.withCalibrationAuthoring(() -> copilot.contradictions(request, criterion));
    } catch (RuntimeException exception) {
      throw copilotFailure(exception);
    }
  }

  private CodedException copilotFailure(RuntimeException exception) {
    var safe = CodedException.withStatus(SERVICE_UNAVAILABLE, "LLM_TEACHER_RULE_COPILOT_UNAVAILABLE",
        "The calibration copilot could not process the rule");
    safe.setStackTrace(exception.getStackTrace());
    return safe;
  }

  private SourceCase source(Scope scope, UUID attempt) {
    return rules.sourceCase(scope.organization(), scope.course(), attempt)
        .orElseThrow(() -> new ResourceNotFoundException("Resolved case or transcript not found"));
  }

  private Request request(Scope scope, SourceCase source, List<FrozenRule> approved) {
    var sanitized = EvaluatorTranscriptScreen.screen(source.transcript(), transcriptLimit).sanitized();
    var bounded = EvaluatorTranscriptBudget.apply(sanitized, transcriptLimit).transcript();
    return new Request(scope.course(), scope.actor(), bounded.toString(), source.scores(), source.originalScores(), approved);
  }

  private void validate(String criterion, SourceCase source) {
    List<String> texts = new ArrayList<>();
    source.transcript().forEach(turn -> texts.add(turn.path("content").asText("")));
    if (RuleTextGuard.rejects(criterion, texts)) {
      throw CodedException.withStatus(BAD_REQUEST, VALIDATION_ERROR, "Rule must be an abstract criterion");
    }
  }

  /** Contradiction check answered by the copilot before the lock.
   * @param criterion validated criterion
   * @param checkedIds approved rules the copilot compared
   * @param conflicts approved rules the copilot found contradictory */
  private record Check(String criterion, List<UUID> checkedIds, List<UUID> conflicts) { }

  /** @param organization authenticated organization
   * @param course authorized course
   * @param actor teacher or administrator */
  public record Scope(UUID organization, UUID course, UUID actor) { }

  /** @param ruleId rule to change
   * @param action APPROVE, REJECT or RETIRE
   * @param criterion optional edited criterion
   * @param retireIds approved rules to retire */
  public record Command(UUID ruleId, String action, String criterion, List<UUID> retireIds) {
    /** Copy the identifiers to prevent mutation. */
    public Command {
      retireIds = List.copyOf(retireIds);
    }
  }
}

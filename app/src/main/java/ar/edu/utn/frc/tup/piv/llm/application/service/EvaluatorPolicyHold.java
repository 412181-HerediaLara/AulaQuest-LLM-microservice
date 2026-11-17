package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.model.DeferredRetryAttempt;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiHoldPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionAvailabilityResolver;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionAvailabilityResolver.Reason;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyUse;
import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** Retención de política del evaluador (fase 4a, ADR-032, decisión 8): si la
 * organización no deja servir {@code EVALUATOR} (función en OFF, TEACHER_KEY_ONLY
 * sin key usable, o la key del docente sin servir y sin respaldo), el intento no
 * se evalúa ni cuenta como evaluador caído: queda diferido con la causa y espera
 * {@code ai_hold_hours} a que la key vuelva. Sin fila de política no retiene. */
@Component
public class EvaluatorPolicyHold {
  /** Qué key personal y modelo de la organización rigen. */
  private FunctionAvailabilityResolver availability = FunctionAvailabilityResolver.none();
  /** Modelo asignado a cada función. */
  private final FunctionModelAssignmentPort configs;
  /** Cola de trabajos retenidos. */
  private final AiHoldPort holds;
  /** Reloj contra el que corre el plazo. */
  private final Clock clock;

  /** @param configsParam modelo asignado a cada función
   * @param holdsParam cola de trabajos retenidos */
  @Autowired
  public EvaluatorPolicyHold(FunctionModelAssignmentPort configsParam, AiHoldPort holdsParam) {
    this(configsParam, holdsParam, Clock.systemUTC());
  }

  EvaluatorPolicyHold(FunctionModelAssignmentPort configsParam, AiHoldPort holdsParam, Clock clockParam) {
    this.configs = configsParam;
    this.holds = holdsParam;
    this.clock = clockParam;
  }

  /** @param personalKeysParam activaciones de la key personal por curso */
  @Autowired(required = false)
  void setPersonalKeys(PersonalKeyRouting personalKeysParam) {
    this.availability = new FunctionAvailabilityResolver(personalKeysParam);
  }

  /** @param course curso del intento
   * @param learner alumno del intento, o {@code null}: cuenta para su tope
   * @return la retención que impone la política, o vacío si el evaluador sirve
   *     (o si falta el modelo o la organización no tiene política guardada) */
  public Optional<Hold> holdFor(UUID course, UUID learner) {
    var context = availability.policyContext();
    if (context == null || course == null) {
      return Optional.empty();
    }
    var policy = context.policy(context.organizationOf(course).orElse(null), course, ModelFunction.EVALUATOR);
    if (policy.version() == 0) {
      return Optional.empty();
    }
    var decision = AiCallScope.with(new AiCallAttribution(AiCallDomain.EVALUATOR, course, learner),
        () -> availability.decide(FunctionAvailabilityResolver.query(ModelFunction.EVALUATOR,
            PersonalKeyUse.EVALUATOR, () -> configs.findConfiguration(ModelFunction.EVALUATOR, course))));
    if (!decision.unavailable() || !decision.byPolicy()) {
      return Optional.empty();
    }
    return causeOf(decision.reason()).map(cause -> new Hold(cause, Duration.ofHours(policy.aiHoldHours())));
  }

  /** Deja el intento retenido: diferido sin próxima fecha, con causa y plazo.
   * @param attempt intento con su transcripción
   * @param hold retención que impone la política */
  public void park(DeferredRetryAttempt attempt, Hold hold) {
    holds.holdEvaluation(attempt, hold.cause(), clock.instant().plus(hold.duration()));
  }

  // Los cortes de política que retienen el trabajo; el resto (modelo sin
  // asignar, dependencia del moderador) no es de este evaluador.
  private static Optional<String> causeOf(Reason reason) {
    return switch (reason) {
      case FUNCTION_OFF -> Optional.of("FUNCTION_OFF");
      case REQUIRES_TEACHER_KEY -> Optional.of("FUNCTION_REQUIRES_TEACHER_KEY");
      case KEY_SUSPENDED, KEY_NO_BALANCE, STUDENT_CAP, FALLBACK_CAP -> Optional.of("TEACHER_KEY_UNAVAILABLE");
      case NOT_ASSIGNED, DEPENDENCY -> Optional.empty();
    };
  }

  /** @param cause causa de la retención
   * @param duration cuánto espera como máximo */
  public record Hold(String cause, Duration duration) { }
}

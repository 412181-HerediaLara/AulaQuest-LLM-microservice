package ar.edu.utn.frc.tup.piv.llm.adapter.out.inference;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.InferenceModelPort.Route;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionAvailabilityResolver;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionAvailabilityResolver.Query;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionAvailabilityResolver.Reason;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation.WaitReason;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

/** Por dónde sale el evaluador de prácticos con la política de la
 * organización (fase 4a). Sin fila de política rige lo de siempre. */
final class PracticalGraderRoutes {
  /** Resolver que decide. */
  private final FunctionAvailabilityResolver availability;
  /** Consulta del evaluador de prácticos de un curso. */
  private final Function<UUID, Query> query;

  /** @param availabilityParam resolver que decide
   * @param queryParam consulta del evaluador de prácticos de un curso */
  PracticalGraderRoutes(FunctionAvailabilityResolver availabilityParam, Function<UUID, Query> queryParam) {
    this.availability = availabilityParam;
    this.query = queryParam;
  }

  /** @param course curso
   * @return la retiene si la política corta la función (OFF, o TEACHER_KEY_ONLY
   *     sin key usable, o la key sin servir y sin respaldo); la key del docente
   *     si es la que sirve, con o sin política guardada (sin fila, con el respaldo
   *     de la organización); si no, la organización */
  Route route(UUID course) {
    var context = availability.policyContext();
    var attribution = new AiCallAttribution(AiCallDomain.PRACTICAL_GRADER, course, null);
    var decision = AiCallScope.with(attribution, () -> availability.decide(query.apply(course)));
    var policy = context == null ? null
        : context.policy(context.organizationOf(course).orElse(null), course, ModelFunction.PRACTICAL_GRADER);
    if (policy == null || policy.version() == 0) {
      // Sin fila de política, una activación del docente usable alcanza: no hace
      // falta que el admin guarde nada ni que la organización tenga modelo.
      return decision.primary() == FunctionAvailabilityResolver.Source.PERSONAL ? Route.PERSONAL : Route.ORGANIZATION;
    }
    if (decision.unavailable() && decision.byPolicy()) {
      return held(decision.reason())
          .map(reason -> Route.held(reason, Duration.ofHours(policy.aiHoldHours()))).orElse(Route.ORGANIZATION);
    }
    return decision.primary() == FunctionAvailabilityResolver.Source.PERSONAL ? Route.PERSONAL : Route.ORGANIZATION;
  }

  // Los cortes de política que retienen el trabajo; el resto (modelo sin
  // asignar, dependencia del tutor) sigue como hoy.
  private static Optional<WaitReason> held(Reason reason) {
    return switch (reason) {
      case FUNCTION_OFF -> Optional.of(WaitReason.FUNCTION_OFF);
      case REQUIRES_TEACHER_KEY -> Optional.of(WaitReason.FUNCTION_REQUIRES_TEACHER_KEY);
      case KEY_SUSPENDED, KEY_NO_BALANCE, STUDENT_CAP, FALLBACK_CAP -> Optional.of(WaitReason.TEACHER_KEY_UNAVAILABLE);
      case NOT_ASSIGNED, DEPENDENCY -> Optional.empty();
    };
  }
}

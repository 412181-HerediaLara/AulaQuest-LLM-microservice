package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort.ModelCandidate;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor.FailureObservation;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.RoutingAuditTrail;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.TutorOperation;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.ProviderCostScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** El tutor de los alumnos prueba primero la key personal que un docente
 * activó en el curso (decisión del 2026-10-21). Ante cualquier falla, aunque
 * la política de failover frenaría con el mismo protocolo, sigue la cadena del
 * sistema: el alumno no se queda sin tutor por la key de un docente. */
final class PersonalTutorAttempt {
  /** Sin activaciones: el tutor usa solo la cadena del sistema. */
  static final PersonalTutorAttempt NONE = new PersonalTutorAttempt(null);

  /** Registro de la falla de la key, sin datos de la key. */
  private static final Logger LOG = LoggerFactory.getLogger(PersonalTutorAttempt.class);

  /** Activaciones de la key personal, o {@code null}. */
  private final PersonalKeyRouting personalKeys;

  /** @param personalKeysParam activaciones de la key personal, o {@code null} */
  PersonalTutorAttempt(PersonalKeyRouting personalKeysParam) {
    this.personalKeys = personalKeysParam;
  }

  /** @return activación usable antes de planificar las etapas del sistema */
  boolean available() {
    return personalKeys != null && personalKeys.tutor(AiCallScope.current()).isPresent();
  }

  /** @param eligibility revalidación del candidato
   * @param operation plazo y cupo de la operación TUTOR
   * @param trail auditoría del recorrido
   * @param call invocación de un candidato por el Gateway
   * @return la respuesta con la key del docente, o vacío para seguir con el sistema */
  Optional<ModelInvocationResult> attempt(CandidateEligibilityService eligibility,
      TutorOperation operation, RoutingAuditTrail trail, Call call) {
    var candidate = personalKeys == null ? null : personalKeys.tutor(AiCallScope.current()).orElse(null);
    if (candidate == null) {
      return Optional.empty();
    }
    long started = trail.startCandidate();
    // Su precio lo paga el docente: no se mide contra el saldo del alumno.
    if (!operation.examineCandidate()
        || !ProviderCostScope.with(null, () -> eligibility.isEligible(candidate))) {
      trail.skipped(candidate, started);
      return Optional.empty();
    }
    int before = operation.attempts();
    var observation = new AtomicReference<FailureObservation>();
    try {
      var result = call.invoke(candidate, observation);
      trail.succeeded(candidate, started, operation.recoverySucceeded());
      return Optional.of(result);
    } catch (RuntimeException failure) {
      if (observation.get() == null) {
        trail.skipped(candidate, started);
      } else {
        trail.failed(candidate, started, observation.get(), operation.attempts() > before);
      }
      LOG.warn("AI Gateway function=TUTOR falló la key personal del curso ({}); sigue el tutor del sistema",
          failure.getClass().getSimpleName());
      return Optional.empty();
    }
  }

  /** Invocación de un candidato TUTOR por el Gateway. */
  @FunctionalInterface
  interface Call {
    /** @param candidate modelo y key
     * @param observation dónde dejar la decisión del Gateway ante una falla
     * @return la respuesta validada */
    ModelInvocationResult invoke(ModelCandidate candidate, AtomicReference<FailureObservation> observation);
  }
}

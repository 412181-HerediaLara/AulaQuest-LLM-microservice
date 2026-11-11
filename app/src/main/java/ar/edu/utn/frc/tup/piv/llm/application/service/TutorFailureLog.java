package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.InvocationFailurePolicy.Action;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.TutorOperation;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Log de cada candidato TUTOR que falló. Usa el logger de
 * {@link ModelInvocationService}, así las líneas salen igual que antes. */
final class TutorFailureLog {
  /** Diagnóstico técnico sin causas, prompts, respuestas ni credenciales. */
  private static final Logger LOG = LoggerFactory.getLogger(ModelInvocationService.class);

  private TutorFailureLog() { }

  // reason dice en palabras qué pasó y remainingMs cuánto plazo del turno quedaba
  // para el candidato siguiente: con eso se entiende por qué no respondió.
  /** @param function función del perfil TUTOR que falló
   * @param deployment candidato que falló, o {@code null}
   * @param observation hechos seguros de la falla
   * @param operation operación del turno, o {@code null} */
  static void failure(ModelFunction function, ModelDeploymentSummary deployment,
      GatewayExecutor.FailureObservation observation, TutorOperation operation) {
    var decision = observation.decision();
    var facts = observation.facts();
    var failure = facts.failure();
    LOG.warn("AI Gateway function={} deployment={} provider={} model={} signal={} category={} httpStatus={}"
            + " action={} constraint={} progress={} terminal={} attempts={} remainingMs={} reason=\"{}\"",
        function.name(), deployment == null ? null : deployment.id(),
        deployment == null ? null : deployment.provider(),
        deployment == null ? null : deployment.modelId(), facts.signal(),
        failure.category(), failure.httpStatus(),
        decision.action(), decision.nextConstraint(), decision.action().name(),
        decision.action() == Action.STOP ? "STOP" : "NONE",
        observation.attempts(), operation == null ? null : operation.remaining().toMillis(),
        TutorUnavailability.describe(facts.signal(), failure.category()));
  }

  /** @param function función del perfil TUTOR cuyo recorrido terminó
   * @param terminal motivo del fin del recorrido
   * @param attempts intentos consumidos */
  static void terminal(ModelFunction function, String terminal, int attempts) {
    LOG.warn("AI Gateway function={} progress=CHAIN_FINISHED terminal={} attempts={}", function.name(), terminal,
        attempts);
  }
}

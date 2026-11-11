package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.RoutingAuditEvent;
import ar.edu.utn.frc.tup.piv.llm.application.model.RoutingAuditEvent.Attempt;
import ar.edu.utn.frc.tup.piv.llm.application.model.RoutingAuditEvent.Failure;
import ar.edu.utn.frc.tup.piv.llm.application.model.RoutingAuditEvent.Outcome;
import ar.edu.utn.frc.tup.piv.llm.application.model.RoutingAuditEvent.Result;
import ar.edu.utn.frc.tup.piv.llm.application.model.RoutingAuditEvent.Summary;
import ar.edu.utn.frc.tup.piv.llm.application.model.RoutingAuditEvent.Target;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort.ModelCandidate;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor.FailureObservation;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Acumula únicamente hechos seguros del selector en el hilo de la operación. */
public final class RoutingAuditTrail {
  /** Conversión de nanosegundos a milisegundos. */
  private static final long NANOS_PER_MILLI = 1_000_000L;
  /** Inicio monotónico del recorrido. */
  private final long started;
  /** Candidatos observados en orden. */
  private final List<Attempt> attempts = new ArrayList<>();
  /** Resultado por defecto de un corte anterior al éxito. */
  private Outcome outcome = Outcome.STOPPED;
  /** Deployment que respondió, cuando existe. */
  private UUID finalDeploymentId;
  /** Probe HALF_OPEN real del principal que respondió. */
  private boolean returnToPrimary;

  /** Función del perfil TUTOR que se audita. */
  private final ModelFunction function;

  /** Crea una historia vacía de TUTOR al empezar una operación. */
  public RoutingAuditTrail() {
    this(ModelFunction.TUTOR);
  }

  /** Crea una historia vacía al empezar una operación.
   * @param functionParam función del perfil TUTOR auditada */
  public RoutingAuditTrail(ModelFunction functionParam) {
    function = functionParam;
    started = System.nanoTime();
  }

  /** @return instante monotónico para medir un candidato */
  public long startCandidate() {
    return System.nanoTime();
  }

  /** Registra un candidato sin inferencia ni causa supuesta.
   * @param candidate candidato omitido
   * @param candidateStarted inicio monotónico del examen */
  public void skipped(ModelCandidate candidate, long candidateStarted) {
    add(candidate, Result.SKIPPED, candidateStarted, null, false);
  }

  /** Registra el fallo observado; sin despacho se clasifica como omitido.
   * @param candidate candidato que falló
   * @param candidateStarted inicio monotónico del examen
   * @param observation hechos normalizados del Gateway
   * @param dispatched si se despachó una inferencia */
  public void failed(ModelCandidate candidate, long candidateStarted,
      FailureObservation observation, boolean dispatched) {
    add(candidate, dispatched ? Result.FAILED : Result.SKIPPED, candidateStarted,
        observation, dispatched);
  }

  /** Registra la respuesta del candidato final.
   * @param candidate candidato que respondió
   * @param candidateStarted inicio monotónico del examen
   * @param recovered si respondió tras permiso HALF_OPEN */
  public void succeeded(ModelCandidate candidate, long candidateStarted, boolean recovered) {
    add(candidate, Result.SUCCESS, candidateStarted, null, false);
    outcome = Outcome.SUCCESS;
    finalDeploymentId = candidate.deployment().id();
    returnToPrimary = candidate.priority() == 0 && recovered;
  }

  /** Marca agotamiento de candidatos, plazo o intentos. */
  public void exhausted() {
    outcome = Outcome.EXHAUSTED;
  }

  /** Construye un snapshot cerrado para métricas y persistencia.
   * @param actor identidad del llamador
   * @return operación completa e inmutable */
  public RoutingAuditEvent finish(CallerIdentity actor) {
    return new RoutingAuditEvent(UUID.randomUUID(), actor,
        new Summary(function, outcome, finalDeploymentId,
            elapsed(started), returnToPrimary), attempts);
  }

  private void add(ModelCandidate candidate, Result result, long candidateStarted,
      FailureObservation observation, boolean dispatched) {
    var deployment = candidate.deployment();
    Failure failure = observation == null ? null : new Failure(observation.facts().signal(),
        dispatched && observation.facts().signal() == InvocationFailurePolicy.Signal.PROVIDER
            ? observation.facts().failure().category() : null,
        observation.decision().action());
    attempts.add(new Attempt(new Target(candidate.priority(), deployment.id(),
        deployment.provider(), deployment.modelId()), result, elapsed(candidateStarted), failure));
  }

  private static long elapsed(long start) {
    return Math.max(0L, (System.nanoTime() - start) / NANOS_PER_MILLI);
  }
}

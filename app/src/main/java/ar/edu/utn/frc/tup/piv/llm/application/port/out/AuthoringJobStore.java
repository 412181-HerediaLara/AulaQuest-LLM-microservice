package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJob;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJobKind;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Trabajos del asistente del evaluador: los guarda y es la cola del worker.
 * Las transiciones solo se aplican si el trabajo sigue en el mismo intento. */
public interface AuthoringJobStore {

  /** Encola el trabajo, o devuelve el que ya existe con la misma clave.
   * @param job trabajo a encolar
   * @return id del trabajo y si el pedido guardado es el mismo */
  Enqueued enqueue(NewJob job);

  /** @param courseCohortId curso-cohorte dueño
   * @param kind tipo de trabajo
   * @param id identificador
   * @return el trabajo, si es de ese curso y tipo */
  Optional<AuthoringJob> find(UUID courseCohortId, AuthoringJobKind kind, UUID id);

  /** Toma el trabajo más viejo listo para correr, o uno cuyo intento venció. Uno
   * vencido que ya agotó sus intentos no se retoma: queda fallido.
   * @param lease cuánto tiempo queda reservado para este intento
   * @param maxAttempts intentos máximos por trabajo
   * @return el trabajo con su traza, si había alguno */
  Optional<Claimed> claimNext(Duration lease, int maxAttempts);

  /** @param id trabajo
   * @param attempt intento que lo tomó
   * @param result resultado en JSON
   * @return si se aplicó */
  boolean complete(UUID id, int attempt, String result);

  /** @param id trabajo
   * @param attempt intento que lo tomó
   * @param delay espera antes del próximo intento
   * @param code motivo del último fallo
   * @return si se aplicó */
  boolean retryLater(UUID id, int attempt, Duration delay, String code);

  /** @param id trabajo
   * @param attempt intento que lo tomó
   * @param code motivo del fallo definitivo
   * @return si se aplicó */
  boolean fail(UUID id, int attempt, String code);

  /** @param age antigüedad desde el cierre
   * @return cuántos trabajos cerrados se borraron */
  int purgeFinishedBefore(Duration age);

  /** @param owner curso-cohorte y persona
   * @param kind tipo de trabajo
   * @param limit cuántos como máximo
   * @return sus trabajos COMPLETED, el más nuevo primero */
  List<FinishedJob> recentCompleted(AuthoringJob.Owner owner, AuthoringJobKind kind, int limit);

  /** @param owner dueño del trabajo
   * @param kind tipo de trabajo
   * @param key clave de idempotencia
   * @return si existe un trabajo con esa clave y dueño */
  boolean existsByKey(AuthoringJob.Owner owner, AuthoringJobKind kind, UUID key);

  /** @param owner curso-cohorte y persona
   * @param kind tipo de trabajo
   * @return si tiene uno en cola o corriendo */
  boolean hasActive(AuthoringJob.Owner owner, AuthoringJobKind kind);

  /** Serializa, hasta el fin de la transacción, los pedidos de esa persona en
   * ese curso: chequear y encolar quedan juntos.
   * @param owner curso-cohorte y persona */
  void lockOwner(AuthoringJob.Owner owner);

  /** @param owner curso-cohorte y quién lo pide
   * @param kind tipo de trabajo
   * @param input entrada en JSON
   * @param idempotencyKey clave de idempotencia del pedido
   * @param requestHash hash de la entrada, para detectar otra con la misma clave
   * @param trace request id y traceparent del pedido */
  record NewJob(AuthoringJob.Owner owner, AuthoringJobKind kind, String input, UUID idempotencyKey,
      String requestHash, Trace trace) { }

  /** @param requestId identificador del pedido HTTP, o {@code null}
   * @param traceparent traza W3C, o {@code null} */
  record Trace(String requestId, String traceparent) { }

  /** @param id trabajo encolado o existente
   * @param sameRequest si la entrada guardada coincide con la pedida */
  record Enqueued(UUID id, boolean sameRequest) { }

  /** @param job trabajo tomado
   * @param trace traza del pedido original
   * @param organizationId organización guardada en la fila, o {@code null} */
  record Claimed(AuthoringJob job, Trace trace, UUID organizationId) {
    /** Sin organización guardada: la toma del curso.
     * @param jobParam trabajo tomado
     * @param traceParam traza del pedido original */
    public Claimed(AuthoringJob jobParam, Trace traceParam) {
      this(jobParam, traceParam, null);
    }
  }

  /** @param job trabajo terminado
   * @param finishedAt cuándo terminó */
  record FinishedJob(AuthoringJob job, Instant finishedAt) { }
}

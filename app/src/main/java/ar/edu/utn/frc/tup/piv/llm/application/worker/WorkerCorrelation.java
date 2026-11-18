package ar.edu.utn.frc.tup.piv.llm.application.worker;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookIngestionQueuePort.UploadTrace;
import ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.MDC;

/** Correlación de una vuelta de un worker sin request HTTP: deja en el MDC el
 * {@code X-Request-Id} y el {@code traceparent} del trabajo (o unos nuevos si
 * no los trae) y la cohorte, y al cerrar devuelve el MDC como estaba. El AI
 * Gateway arma la traza de cada intento con ese MDC: sin ella rechaza la
 * llamada antes de despacharla. */
final class WorkerCorrelation implements AutoCloseable {
  /** MDC del hilo antes de la vuelta. */
  private final Map<String, String> previous;

  private WorkerCorrelation(String requestId, String traceparent, UUID courseCohortId) {
    previous = MDC.getCopyOfContextMap();
    MDC.put(TraceContext.REQUEST_ID_MDC_KEY,
        TraceContext.isValidRequestId(requestId) ? requestId : UUID.randomUUID().toString());
    MDC.put(TraceContext.TRACEPARENT_MDC_KEY,
        TraceContext.isValidTraceparent(traceparent) ? traceparent : TraceContext.newRoot());
    if (courseCohortId != null) {
      MDC.put(TraceContext.COURSE_COHORT_ID_MDC_KEY, courseCohortId.toString());
    }
  }

  /** @param requestId request que originó el trabajo, o {@code null}
   * @param traceparent traza que originó el trabajo, o {@code null}
   * @param courseCohortId cohorte del trabajo, o {@code null}
   * @return la correlación activa hasta {@link #close()} */
  static WorkerCorrelation bind(String requestId, String traceparent, UUID courseCohortId) {
    return new WorkerCorrelation(requestId, traceparent, courseCohortId);
  }

  /** @param upload correlación guardada al subir la fuente, si quedó
   * @param courseCohortId cohorte de la fuente
   * @return la correlación activa hasta {@link #close()} */
  static WorkerCorrelation bind(Optional<UploadTrace> upload, UUID courseCohortId) {
    return upload.map(trace -> bind(trace.requestId(), trace.traceparent(), courseCohortId))
        .orElseGet(() -> bind(null, null, courseCohortId));
  }

  /** Devuelve el MDC del hilo como estaba antes de la vuelta. */
  @Override
  public void close() {
    TraceContext.restoreMdc(previous);
  }
}

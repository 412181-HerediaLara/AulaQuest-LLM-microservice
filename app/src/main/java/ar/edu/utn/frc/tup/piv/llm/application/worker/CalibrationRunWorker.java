package ar.edu.utn.frc.tup.piv.llm.application.worker;

import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import java.util.UUID;
import org.slf4j.MDC;
import ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationRunQueuePort;
import ar.edu.utn.frc.tup.piv.llm.application.service.RealCalibrationExecutor;
import jakarta.annotation.PreDestroy;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Cola con `SKIP LOCKED` sobre PostgreSQL: dispara corridas de calibración en
 * estado QUEUED. */
@Component
public class CalibrationRunWorker {
  /** Repositorio de corridas de calibración, usado para reclamar el próximo
   * trabajo en cola. */
  private final CalibrationRunQueuePort runs;
  /** Ejecuta la corrida de calibración ya reclamada. */
  private final RealCalibrationExecutor executor;
  /** Organización de la corrida mientras se ejecuta. */
  private final OrganizationScopeContext organizations;
  // Una corrida puede esperar minutos a que el proveedor libere su cupo: en el
  // hilo único de @Scheduled frenaría el outbox y los demás workers.
  /** Hilo propio de las corridas. */
  private final ExecutorService lane =
      Executors.newSingleThreadExecutor(Thread.ofPlatform().name("calibration-run").daemon().factory());
  /** Hay una corrida en el hilo propio. */
  private final AtomicBoolean busy = new AtomicBoolean();

  /** @param runsParam repositorio de corridas de calibración
   * @param executorParam ejecutor de la corrida reclamada
   * @param organizationsParam organización de la corrida */
  public CalibrationRunWorker(CalibrationRunQueuePort runsParam, RealCalibrationExecutor executorParam,
      OrganizationScopeContext organizationsParam) {
    this.runs = runsParam;
    this.executor = executorParam;
    this.organizations = organizationsParam;
  }

  /** Pasa la próxima corrida al hilo propio, si no hay otra en curso. */
  @Scheduled(
      initialDelayString = "${llm.calibrations.dispatch-delay-ms:1000}",
      fixedDelayString = "${llm.calibrations.dispatch-delay-ms:1000}")
  public void tick() {
    if (busy.compareAndSet(false, true)) {
      lane.execute(() -> {
        try {
          dispatch();
        } finally {
          busy.set(false);
        }
      });
    }
  }

  /** Reclama la próxima corrida en cola (si hay alguna) y la ejecuta. */
  public void dispatch() {
    runs.claimNextQueuedRunId().ifPresent(this::executeClaimed);
  }

  private void executeClaimed(UUID runId) {
    var previous = MDC.getCopyOfContextMap();
    // Execution-local correlation, not a reconstructed HTTP parent from the
    // queue.
    MDC.clear();
    MDC.put(TraceContext.REQUEST_ID_MDC_KEY, runId.toString());
    MDC.put(TraceContext.TRACEPARENT_MDC_KEY,
        TraceContext.newRoot());
    try {
      executeInItsOrganization(runId);
    } finally {
      if (previous == null) {
        MDC.clear();
      } else {
        MDC.setContextMap(previous);
      }
    }
  }

  // El evaluador, su key y el tope son los de la organización de la corrida.
  // Sin una conocida corre sin organización: el ejecutor no encuentra modelo
  // ni key que valga y la corrida termina FAILED, sin reintentarse.
  private void executeInItsOrganization(UUID runId) {
    var organization = runs.organizationOfRun(runId);
    if (organization.isEmpty()) {
      executor.execute(runId);
      return;
    }
    try (var ignored = organizations.bindOrganization(organization.get())) {
      executor.execute(runId);
    }
  }

  /** Corta el hilo propio al apagar el servicio. */
  @PreDestroy
  public void stop() {
    lane.shutdownNow();
  }
}

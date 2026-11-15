package ar.edu.utn.frc.tup.piv.llm.application.worker;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/** Hilos propios de las inferencias de prácticos, con un tope de corridas a la
 * vez. Así una ráfaga no ocupa el hilo único de {@code @Scheduled}, que
 * comparten el outbox y los demás workers. El lugar se reserva antes de tomar
 * la operación: nunca se reclama más de lo que puede empezar ya. */
final class PracticalDispatchLane {
  /** Segundos que se espera a las inferencias en vuelo al apagar. */
  private static final long SHUTDOWN_WAIT_SECONDS = 10;
  /** Lugares libres: uno por inferencia que puede correr a la vez. */
  private final Semaphore slots;
  /** Hilos que ejecutan las inferencias. */
  private final ExecutorService threads;

  /** @param concurrency inferencias que pueden correr a la vez */
  PracticalDispatchLane(int concurrency) {
    this.slots = new Semaphore(concurrency);
    this.threads = Executors.newFixedThreadPool(concurrency,
        Thread.ofPlatform().name("practical-inference-", 0).daemon().factory());
  }

  /** Reserva lugares para las operaciones que se van a tomar.
   * @param wanted cuántos lugares se piden como máximo
   * @return cuántos se reservaron; cero si todos están ocupados */
  int reserve(int wanted) {
    int reserved = 0;
    while (reserved < wanted && slots.tryAcquire()) {
      reserved++;
    }
    return reserved;
  }

  /** Devuelve los lugares reservados que no se usaron.
   * @param unused cuántos lugares sobraron */
  void release(int unused) {
    slots.release(unused);
  }

  /** Corre el trabajo en un lugar ya reservado y lo libera al terminar.
   * @param work avance de una operación */
  void submit(Runnable work) {
    try {
      threads.execute(() -> {
        try {
          work.run();
        } finally {
          slots.release();
        }
      });
    } catch (RejectedExecutionException stopped) {
      // El servicio se está apagando: la operación conserva su turno.
      slots.release();
    }
  }

  /** Deja de aceptar trabajo y espera un momento a lo que está en vuelo. */
  void close() {
    threads.shutdown();
    try {
      if (!threads.awaitTermination(SHUTDOWN_WAIT_SECONDS, TimeUnit.SECONDS)) {
        threads.shutdownNow();
      }
    } catch (InterruptedException interrupted) {
      threads.shutdownNow();
      Thread.currentThread().interrupt();
    }
  }
}

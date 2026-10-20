package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag;

import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Ejecuta un OCR con presupuesto en un pool acotado. Tesseract es una llamada
 * nativa que no se puede interrumpir: tras un timeout el hilo sigue hasta que la
 * librería termina, así que el pool limita la cantidad de hilos colgados. */
final class OcrBudget {

  /** Diagnóstico de OCR no disponible o vencido. */
  private static final Logger LOG = LoggerFactory.getLogger(OcrBudget.class);

  /** Hilos de OCR simultáneos. */
  private static final int OCR_MAX_THREADS = 2;

  /** Ejecutor daemon de hilos limitados para el render + OCR por presupuesto (B2). */
  private static final ThreadPoolExecutor EXECUTOR = newOcrExecutor();

  private OcrBudget() {
    // Utilidad de ejecución: no instanciable.
  }

  /** Corre el OCR en un hilo aparte, cancelable al vencer el presupuesto (B2).
   * @param ocr trabajo de render + Tesseract, que ya degrada sus fallos a vacío
   * @param budget presupuesto máximo, o {@code null} sin tope
   * @param target qué se reconoce, para los mensajes
   * @param onTimeout resultado al vencer
   * @return el texto reconocido, o vacío si falla */
  static Optional<String> run(
      Supplier<Optional<String>> ocr,
      Duration budget,
      String target,
      Supplier<Optional<String>> onTimeout) {
    if (budget == null || budget.isZero() || budget.isNegative()) {
      return ocr.get();
    }
    Future<Optional<String>> task = EXECUTOR.submit(ocr::get);
    try {
      return task.get(budget.toNanos(), TimeUnit.NANOSECONDS);
    } catch (TimeoutException timeout) {
      abandon(task);
      LOG.warn("OCR excedió el presupuesto de {} ms en {}", budget.toMillis(), target);
      return onTimeout.get();
    } catch (InterruptedException interrupted) {
      abandon(task);
      Thread.currentThread().interrupt();
      return Optional.empty();
    } catch (ExecutionException failed) {
      if (failed.getCause() instanceof Error error) {
        rethrowIfFatal(error);
      }
      LOG.warn("OCR falló en {}: {}", target, failed.getMessage());
      return Optional.empty();
    }
  }

  /** @param failure error capturado durante el OCR
   * @throws VirtualMachineError si el error compromete la JVM */
  static void rethrowIfFatal(Error failure) {
    if (failure instanceof VirtualMachineError) {
      throw failure;
    }
  }

  /** Cancela la página y la saca de la cola si todavía no empezó.
   * @param task tarea de OCR a cancelar */
  private static void abandon(Future<Optional<String>> task) {
    task.cancel(true);
    EXECUTOR.remove((Runnable) task);
  }

  private static ThreadPoolExecutor newOcrExecutor() {
    return new ThreadPoolExecutor(
        OCR_MAX_THREADS,
        OCR_MAX_THREADS,
        0L,
        TimeUnit.MILLISECONDS,
        new LinkedBlockingQueue<>(),
        runnable -> {
          Thread thread = new Thread(runnable, "rag-ocr");
          thread.setDaemon(true);
          return thread;
        });
  }
}

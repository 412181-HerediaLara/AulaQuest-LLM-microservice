package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentMentionLogPort;
import java.time.Duration;
import java.util.Optional;
import java.util.function.Supplier;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Procesa una mención una sola vez por {@code message_id} (#6686) sin
 * retener conexiones: reserva la fila, procesa y la completa; un pedido
 * simultáneo espera el resultado guardado con un tope y, si vence, 409. */
final class MentionIdempotency {

  /** Detalle del 409 cuando el mismo mensaje sigue en proceso. */
  static final String IN_PROGRESS_MESSAGE =
      "La mención se está procesando; reintentá en unos segundos.";

  /** Registro donde vive la reserva y el resultado. */
  private final AgentMentionLogPort log;
  /** Rearma la respuesta guardada. */
  private final MentionReplay replay;
  /** Tope de espera por el resultado de otro pedido. */
  private final Duration maxWait;
  /** Intervalo entre lecturas mientras se espera. */
  private final Duration pollInterval;

  /** @param logParam registro de menciones
   * @param replayParam rearma la respuesta guardada
   * @param maxWaitParam tope de espera por el resultado de otro pedido
   * @param pollIntervalParam intervalo entre lecturas */
  MentionIdempotency(
      AgentMentionLogPort logParam,
      MentionReplay replayParam,
      Duration maxWaitParam,
      Duration pollIntervalParam) {
    this.log = logParam;
    this.replay = replayParam;
    this.maxWait = maxWaitParam;
    this.pollInterval = pollIntervalParam;
  }

  /** Resultado final ya guardado, si es repetible; no espera ni reserva.
   * @param request mención recibida
   * @return la respuesta de la primera vez, o vacía */
  Optional<AgentMentionService.Response> stored(AgentMentionService.Request request) {
    return log.find(request.messageId())
        .filter(recorded -> !recorded.inProgress())
        .flatMap(recorded -> replay.responseFor(recorded, request));
  }

  /** @param request mención recibida
   * @param pending la mención como fila a reservar
   * @param process procesamiento completo, que registra su resultado
   * @return la respuesta propia o la repetida */
  Optional<AgentMentionService.Response> run(
      AgentMentionService.Request request,
      AgentMentionLogPort.Entry pending,
      Supplier<Optional<AgentMentionService.Response>> process) {
    long deadline = System.nanoTime() + maxWait.toNanos();
    while (!log.claim(pending)) {
      Optional<AgentMentionLogPort.Recorded> recorded = log.find(request.messageId());
      if (recorded.isPresent() && !recorded.get().inProgress()) {
        // Final y no reservable: se repite, o se procesa de cero sin pisarlo.
        return replay.responseFor(recorded.get(), request).or(process);
      }
      if (System.nanoTime() > deadline) {
        throw new ResponseStatusException(HttpStatus.CONFLICT, IN_PROGRESS_MESSAGE);
      }
      pause();
    }
    return processClaimed(request, process);
  }

  private Optional<AgentMentionService.Response> processClaimed(
      AgentMentionService.Request request,
      Supplier<Optional<AgentMentionService.Response>> process) {
    try {
      return process.get();
    } catch (RuntimeException failure) {
      // Los cortes esperables ya guardaron su resultado:
      // esto solo borra la reserva huérfana.
      log.release(request.messageId());
      throw failure;
    }
  }

  private void pause() {
    try {
      Thread.sleep(pollInterval.toMillis());
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      throw new ResponseStatusException(HttpStatus.CONFLICT, IN_PROGRESS_MESSAGE, interrupted);
    }
  }
}

package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import java.io.IOException;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** Difunde por Server-Sent Events los cambios de modelo activo del evaluador a
 * los suscriptores. */
@Component
public class EvaluatorModelEvents {
  /** Suscriptores SSE activos. */
  private final Set<SseEmitter> emitters;

  /** Crea el publicador de eventos SSE. */
  public EvaluatorModelEvents() {
    this.emitters = ConcurrentHashMap.newKeySet();
  }

  /** Registra un nuevo suscriptor de eventos, sin timeout (se mantiene abierto
   * hasta que el cliente cierre la conexión o falle el envío).
   * @return el emitter registrado. */
  public SseEmitter subscribe() {
    SseEmitter emitter = new SseEmitter(0L);
    emitters.add(emitter);
    emitter.onCompletion(() -> emitters.remove(emitter));
    emitter.onTimeout(() -> emitters.remove(emitter));
    return emitter;
  }

  /** Notifica a todos los suscriptores que cambió el modelo activo del
   * evaluador. Los emitters que fallan al enviar (conexión cerrada) se dan de
   * baja automáticamente.
   * @param payload datos del nuevo modelo activo a enviar. */
  public void activeModelChanged(Object payload) {
    emitters.removeIf(
        emitter -> {
          try {
            emitter.send(SseEmitter.event().name("active-model").data(payload));
            return false;
          } catch (IOException exception) {
            return true;
          }
        });
  }
}

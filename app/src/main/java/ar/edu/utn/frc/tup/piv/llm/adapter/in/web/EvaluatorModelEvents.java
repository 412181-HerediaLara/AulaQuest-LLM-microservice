package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import java.io.IOException;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** Difunde por Server-Sent Events los cambios de modelo activo del evaluador a
 * los suscriptores de la organización que lo activó. */
@Component
public class EvaluatorModelEvents {
  /** Suscriptores SSE activos. */
  private final Set<Subscriber> subscribers;

  /** Un suscriptor y la organización del request con que se suscribió.
   * @param emitter conexión SSE abierta
   * @param organization organización del suscriptor, o {@code null} si no tenía */
  record Subscriber(SseEmitter emitter, UUID organization) { }

  /** Crea el publicador de eventos SSE. */
  public EvaluatorModelEvents() {
    this.subscribers = ConcurrentHashMap.newKeySet();
  }

  /** Registra un nuevo suscriptor de eventos, sin timeout (se mantiene abierto
   * hasta que el cliente cierre la conexión o falle el envío).
   * @param organization organización del suscriptor, o {@code null} si no tiene
   * @return el emitter registrado. */
  public SseEmitter subscribe(UUID organization) {
    SseEmitter emitter = new SseEmitter(0L);
    Subscriber subscriber = new Subscriber(emitter, organization);
    subscribers.add(subscriber);
    emitter.onCompletion(() -> subscribers.remove(subscriber));
    emitter.onTimeout(() -> subscribers.remove(subscriber));
    return emitter;
  }

  /** Notifica que cambió el modelo activo, solo a los suscriptores de esa
   * organización: el evento lleva el nombre de su key. Los que fallan al
   * enviar (conexión cerrada) se dan de baja.
   * @param organization organización que activó el modelo
   * @param payload datos del nuevo modelo activo a enviar. */
  public void activeModelChanged(UUID organization, Object payload) {
    subscribers.removeIf(
        subscriber -> {
          if (organization == null || !organization.equals(subscriber.organization())) {
            return false;
          }
          try {
            subscriber.emitter().send(SseEmitter.event().name("active-model").data(payload));
            return false;
          } catch (IOException exception) {
            return true;
          }
        });
  }
}

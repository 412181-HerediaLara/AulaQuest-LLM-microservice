package ar.edu.utn.frc.tup.piv.llm.application.service.assistant;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/** Steps running on this instance, so that one can be cancelled while the model is answering.
 * A step runs on one replica only; cancelling reaches it when the request lands on the same replica. */
@Component
public class AssistantInFlight {
  /** Running steps by id. */
  private final Map<UUID, Running> running = new ConcurrentHashMap<>();

  /** A step being answered.
   * @param organizationId organization of the step
   * @param learnerId student of the step
   * @param thread thread answering it
   * @param cancelled whether a cancel was requested */
  private record Running(UUID organizationId, UUID learnerId, Thread thread, boolean cancelled) { }

  /** Marks a step as running on the current thread.
   * @param stepId step
   * @param organizationId organization of the step
   * @param learnerId student of the step */
  public void register(UUID stepId, UUID organizationId, UUID learnerId) {
    running.put(stepId, new Running(organizationId, learnerId, Thread.currentThread(), false));
  }

  /** @param stepId step that finished or failed
   * @return whether it had been cancelled */
  public boolean finish(UUID stepId) {
    Running removed = running.remove(stepId);
    boolean wasCancelled = removed != null && removed.cancelled();
    if (wasCancelled) {
      Thread.interrupted();
    }
    return wasCancelled;
  }

  /** Asks the step to stop: its thread is interrupted, which aborts the provider call.
   * @param stepId step to cancel
   * @param organizationId organization of the caller
   * @return {@code true} when the step was running here, in the caller's organization */
  public boolean cancel(UUID stepId, UUID organizationId) {
    Running current = running.get(stepId);
    if (current == null || !current.organizationId().equals(organizationId)) {
      return false;
    }
    running.put(stepId, new Running(current.organizationId(), current.learnerId(), current.thread(), true));
    current.thread().interrupt();
    return true;
  }

  /** @param stepId step to check
   * @return whether a cancel was requested for it */
  public boolean isCancelled(UUID stepId) {
    Running current = running.get(stepId);
    return current != null && current.cancelled();
  }
}

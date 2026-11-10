package ar.edu.utn.frc.tup.piv.llm.application.service.assistant;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/** Steps running on this instance, so one can be cancelled while the model
 * answers. A step runs on one replica: a cancel reaches it on that replica. */
@Component
public class AssistantInFlight {
  /** Running steps by id. */
  private final Map<UUID, Running> running;

  /** Starts with no running step. */
  public AssistantInFlight() {
    this.running = new ConcurrentHashMap<>();
  }

  /** A step being answered.
   * @param organizationId organization of the step
   * @param learnerId student of the step
   * @param thread thread answering it
   * @param canceller stops a streamed call, or {@code null} to interrupt
   * @param cancelled whether a cancel was requested */
  private record Running(UUID organizationId, UUID learnerId, Thread thread,
      Runnable canceller, boolean cancelled) { }

  /** Marks a step as running on the current thread.
   * @param stepId step
   * @param organizationId organization of the step
   * @param learnerId student of the step */
  public void register(UUID stepId, UUID organizationId, UUID learnerId) {
    register(stepId, organizationId, learnerId, null);
  }

  /** Marks a step as running on the current thread.
   * @param stepId step
   * @param organizationId organization of the step
   * @param learnerId student of the step
   * @param canceller stops a streamed call, or {@code null} to interrupt */
  public void register(UUID stepId, UUID organizationId, UUID learnerId,
      Runnable canceller) {
    running.put(stepId, new Running(organizationId, learnerId,
        Thread.currentThread(), canceller, false));
  }

  /** @param stepId step that finished or failed
   * @return whether it had been cancelled */
  public boolean finish(UUID stepId) {
    Running removed = running.remove(stepId);
    boolean wasCancelled = removed != null && removed.cancelled();
    if (wasCancelled && removed.canceller() == null) {
      Thread.interrupted();
    }
    return wasCancelled;
  }

  /** Asks the step to stop, once: it aborts the stream or interrupts the
   * thread. Atomic with {@link #finish}, so a finished step is never touched.
   * @param stepId step to cancel
   * @param organizationId organization of the caller
   * @return {@code true} when the step runs here, in that organization */
  public boolean cancel(UUID stepId, UUID organizationId) {
    boolean[] found = {false};
    running.computeIfPresent(stepId, (id, current) -> {
      if (!Objects.equals(current.organizationId(), organizationId)) {
        return current;
      }
      found[0] = true;
      if (current.cancelled()) {
        return current;
      }
      if (current.canceller() == null) {
        current.thread().interrupt();
      } else {
        current.canceller().run();
      }
      return new Running(current.organizationId(), current.learnerId(),
          current.thread(), current.canceller(), true);
    });
    return found[0];
  }

  /** @param stepId step to check
   * @return whether a cancel was requested for it */
  public boolean isCancelled(UUID stepId) {
    Running current = running.get(stepId);
    return current != null && current.cancelled();
  }
}

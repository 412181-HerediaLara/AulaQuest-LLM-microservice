package ar.edu.utn.frc.tup.piv.llm.provider.spi;

import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Handle shared by the caller and an adapter for one stream: the caller cancels, the adapter registers how
 * to abort its HTTP call, and the deadline watchdog expires it. Thread safe. */
@SuppressWarnings({"PMD.CommentSize", "PMD.AtLeastOneConstructor"})
public final class StreamControl {
  /** Daemon timer shared by every stream; cancelled tasks are removed. */
  private static final ScheduledThreadPoolExecutor WATCHDOG = newWatchdog();

  /** Whether the caller cancelled. */
  private volatile boolean cancelled;
  /** Whether the deadline passed. */
  private volatile boolean expired;
  /** Aborts the in-flight HTTP call. */
  private volatile Runnable abort;

  private static ScheduledThreadPoolExecutor newWatchdog() {
    var executor = (ScheduledThreadPoolExecutor) Executors.newScheduledThreadPool(1, task -> {
      Thread thread = new Thread(task, "provider-stream-watchdog");
      thread.setDaemon(true);
      return thread;
    });
    executor.setRemoveOnCancelPolicy(true);
    return executor;
  }

  /** Cancels the stream and aborts the HTTP call in flight. Idempotent. */
  public void cancel() {
    cancelled = true;
    abortNow();
  }

  /** Marks the deadline as passed and aborts the HTTP call in flight. */
  public void expire() {
    expired = true;
    abortNow();
  }

  /** Registers how to abort the HTTP call; runs it at once if the stream already stopped.
   * @param abortParam closes the connection */
  public void attach(Runnable abortParam) {
    this.abort = abortParam;
    if (cancelled || expired) {
      abortParam.run();
    }
  }

  /** @return whether the caller cancelled */
  public boolean isCancelled() {
    return cancelled;
  }

  /** @return whether the deadline passed */
  public boolean isExpired() {
    return expired;
  }

  /** @throws InvocationDeadlineExceededException if the deadline passed
   * @throws StreamCancelledException if the caller cancelled */
  public void throwIfStopped() {
    if (expired) {
      throw new InvocationDeadlineExceededException();
    }
    if (cancelled) {
      throw new StreamCancelledException();
    }
  }

  /** Expires this stream after the given time.
   * @param remaining time left of the aggregate deadline
   * @return the scheduled task, to cancel when the stream ends */
  public ScheduledFuture<?> expireAfter(Duration remaining) {
    return WATCHDOG.schedule(this::expire, Math.max(1, remaining.toMillis()), TimeUnit.MILLISECONDS);
  }

  private void abortNow() {
    Runnable current = abort;
    if (current != null) {
      current.run();
    }
  }
}

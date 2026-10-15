package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.notification.NotificationRequest;

/** Durable request for delivery by the platform notification service. */
public interface NotificationPort {
  /** Enqueues once in the caller's transaction.
   * @param request safe recipient and event metadata
   * @param correlation required transport context
   * @return true when a new request was persisted
   */
  boolean request(NotificationRequest request, Correlation correlation);

  /** Required transport headers, never part of the public event payload.
   * @param requestId request identifier
   * @param traceparent W3C trace context
   */
  record Correlation(String requestId, String traceparent) {
    /** Maximum accepted request identifier length. */
    private static final int MAX_REQUEST_ID_LENGTH = 128;
    /** Start of the W3C trace identifier. */
    private static final int TRACE_ID_START = 3;
    /** End of the W3C trace identifier. */
    private static final int TRACE_ID_END = 35;
    /** Start of the W3C span identifier. */
    private static final int SPAN_ID_START = 36;
    /** End of the W3C span identifier. */
    private static final int SPAN_ID_END = 52;

    /** Reject missing or invalid trace context. */
    public Correlation {
      if (requestId == null || requestId.isBlank() || requestId.length() > MAX_REQUEST_ID_LENGTH
          || traceparent == null
          || !traceparent.matches("00-[0-9a-f]{32}-[0-9a-f]{16}-[0-9a-f]{2}")
          || "00000000000000000000000000000000".equals(
              traceparent.substring(TRACE_ID_START, TRACE_ID_END))
          || "0000000000000000".equals(traceparent.substring(SPAN_ID_START, SPAN_ID_END))) {
        throw new IllegalArgumentException("NOTIFICATION_CORRELATION_INVALID");
      }
    }
  }
}

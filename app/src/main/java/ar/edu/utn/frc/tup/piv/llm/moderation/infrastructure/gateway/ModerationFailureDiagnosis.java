package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.gateway;

import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayFailureSignal;
import org.springframework.web.client.RestClientResponseException;

/** Operational diagnosis uses types and HTTP status, never provider messages. */
public final class ModerationFailureDiagnosis {
  /** Bounded cause traversal. */
  private static final int MAX_CAUSE_DEPTH = 10;
  /** External provider rate limit. */
  private static final int RATE_LIMIT_STATUS = 429;
  /** First upstream server error status. */
  private static final int SERVER_ERROR_STATUS = 500;
  private ModerationFailureDiagnosis() { }

  /** @param failure internal cause
   * @return bounded public diagnosis */
  public static String of(Throwable failure) {
    var signal = GatewayFailureSignal.from(failure).signal();
    return switch (signal) {
      case ATTEMPT_TIMEOUT, DEADLINE_EXHAUSTED -> "TIMEOUT";
      case BREAKER_REJECTED -> "CIRCUIT_OPEN";
      case SECRET_STORE_UNAVAILABLE -> "CREDENTIAL_UNAVAILABLE";
      case INVALID_RESPONSE -> "INVALID_MODEL_RESPONSE";
      default -> providerCause(failure);
    };
  }

  private static String providerCause(Throwable failure) {
    Throwable current = failure;
    for (int depth = 0; current != null && depth < MAX_CAUSE_DEPTH; depth++) {
      if (current instanceof RestClientResponseException response) {
        int status = response.getStatusCode().value();
        if (status == RATE_LIMIT_STATUS) {
          return "PROVIDER_RATE_LIMITED";
        }
        return status >= SERVER_ERROR_STATUS ? "PROVIDER_UNAVAILABLE" : "PROVIDER_REJECTED";
      }
      if (current instanceof IllegalStateException || current instanceof IllegalArgumentException) {
        return "INVALID_MODEL_RESPONSE";
      }
      current = current.getCause();
    }
    return "TECHNICAL_FAILURE";
  }
}

package ar.edu.utn.frc.tup.piv.llm.messaging.kafka;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.UUID;

/** Payload of the authoring ChangeSet status events on {@code llm.events}.
 * It is a notification only: it never carries the ChangeSet itself.
 * @param requestId durable authoring request, also the Kafka Message Key
 * @param courseCohortId cohort that owns the request
 * @param challengeId challenge the ChangeSet applies to
 * @param status {@code READY} or {@code FAILED}
 * @param failureCode safe failure code, only when {@code FAILED}
 * @param changeSetSha256 hash of the stored ChangeSet, only when {@code READY} */
@SuppressWarnings({"PMD.CommentSize", "PMD.ExcessiveParameterList"})
@JsonInclude(JsonInclude.Include.NON_NULL)
public record AuthoringChangeSetStatusPayload(
    @JsonProperty("request_id") UUID requestId,
    @JsonProperty("course_cohort_id") UUID courseCohortId,
    @JsonProperty("challenge_id") UUID challengeId,
    @JsonProperty("status") String status,
    @JsonProperty("failure_code") String failureCode,
    @JsonProperty("change_set_sha256") String changeSetSha256) {

  /** Event type announcing a ready ChangeSet. */
  public static final String READY_EVENT = "AUTHORING_CHANGESET_READY";
  /** Event type announcing a terminally failed request. */
  public static final String FAILED_EVENT = "AUTHORING_CHANGESET_FAILED";
  /** Wire status of a ready request. */
  public static final String READY = "READY";
  /** Wire status of a failed request. */
  public static final String FAILED = "FAILED";

  /** @return the event type that carries this payload */
  public String eventType() {
    return READY.equals(status) ? READY_EVENT : FAILED_EVENT;
  }
}

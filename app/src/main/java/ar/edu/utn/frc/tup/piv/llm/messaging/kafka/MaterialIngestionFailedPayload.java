package ar.edu.utn.frc.tup.piv.llm.messaging.kafka;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.UUID;

/** Wire payload of the legacy permanent material-ingestion failure event.
 *
 * @param courseCohortId owning cohort
 * @param contentId stable material identifier
 * @param reason stable failure code
 * @param details stable failure subtype without a URL or exception */
public record MaterialIngestionFailedPayload(
    @JsonProperty("course_cohort_id") UUID courseCohortId,
    @JsonProperty("content_id") String contentId,
    String reason,
    String details) { }

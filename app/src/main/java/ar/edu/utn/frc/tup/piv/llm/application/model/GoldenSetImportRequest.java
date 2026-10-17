package ar.edu.utn.frc.tup.piv.llm.application.model;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.UUID;

/** @param course course receiving the batch
 * @param version target Golden Set version
 * @param format input row format
 * @param key idempotency key
 * @param actor user creating the batch
 * @param rows imported case rows */
public record GoldenSetImportRequest(
    UUID course, UUID version, String format, UUID key, UUID actor, List<JsonNode> rows) {
  /** Copies imported row values. */
  public GoldenSetImportRequest {
    rows = List.copyOf(rows);
  }
}

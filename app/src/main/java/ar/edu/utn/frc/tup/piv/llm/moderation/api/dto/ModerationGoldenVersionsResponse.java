package ar.edu.utn.frc.tup.piv.llm.moderation.api.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Versiones del golden set, de la más nueva a la más vieja.
 * @param items las versiones */
public record ModerationGoldenVersionsResponse(@JsonProperty("items") List<Item> items) {

  /** Una versión; {@code identity} y {@code origin} viajan al mismo nivel.
   * @param identity identidad de la versión
   * @param origin quién la creó, cuándo y por qué
   * @param changes cambios contra la versión padre, sin texto de mensajes */
  public record Item(
      @JsonUnwrapped Identity identity,
      @JsonUnwrapped Origin origin,
      @JsonProperty("changes") List<Change> changes) {
  }

  /** @param version número de versión
   * @param labelsHash hash de las etiquetas
   * @param parentVersion versión de la que nace, nula en la semilla
   * @param caseCount cantidad de casos */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public record Identity(
      @JsonProperty("version") int version,
      @JsonProperty("labels_hash") String labelsHash,
      @JsonProperty("parent_version") Integer parentVersion,
      @JsonProperty("case_count") int caseCount) {
  }

  /** @param reason motivo del cambio
   * @param actor ADMIN que lo hizo, nulo en la semilla
   * @param createdAt cuándo se creó */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public record Origin(
      @JsonProperty("reason") String reason,
      @JsonProperty("actor") UUID actor,
      @JsonProperty("created_at") Instant createdAt) {
  }

  /** @param caseRef referencia del caso
   * @param kind ADDED, REMOVED o RELABELED
   * @param from severidad antes (LOW, MEDIUM, HIGH), nula si el caso es nuevo
   * @param to severidad después, nula si el caso salió */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public record Change(
      @JsonProperty("case_ref") String caseRef,
      @JsonProperty("kind") String kind,
      @JsonProperty("from") String from,
      @JsonProperty("to") String to) {
  }
}

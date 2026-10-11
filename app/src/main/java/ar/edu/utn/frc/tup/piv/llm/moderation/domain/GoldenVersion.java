package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Una versión inmutable del golden set (MOD-H12). La v1 es la semilla.
 * @param lineage número, hash de etiquetas y versión padre
 * @param provenance motivo y autor del cambio
 * @param caseCount cantidad de casos
 * @param diff cambios contra la versión padre
 * @param createdAt cuándo se creó, {@code null} antes de guardarse */
public record GoldenVersion(
    Lineage lineage,
    Provenance provenance,
    int caseCount,
    List<GoldenChange> diff,
    Instant createdAt) {

  /** @param version número de versión, desde 1
   * @param labelsHash hash de las etiquetas de todos sus casos
   * @param parentVersion versión de la que nace, {@code null} en la semilla */
  public record Lineage(int version, String labelsHash, Integer parentVersion) {
  }

  /** @param reason motivo del cambio
   * @param actor ADMIN que lo hizo, {@code null} en la semilla */
  public record Provenance(String reason, UUID actor) {
  }

  /** Compacto: copia inmutable del diff. */
  public GoldenVersion {
    diff = List.copyOf(diff);
  }

  /** @return número de versión */
  public int version() {
    return lineage.version();
  }

  /** @return hash de las etiquetas de todos sus casos */
  public String labelsHash() {
    return lineage.labelsHash();
  }

  /** @return versión de la que nace, {@code null} en la semilla */
  public Integer parentVersion() {
    return lineage.parentVersion();
  }

  /** @return motivo del cambio */
  public String reason() {
    return provenance.reason();
  }

  /** @return ADMIN que lo hizo, {@code null} en la semilla */
  public UUID actor() {
    return provenance.actor();
  }
}

package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** Una versión de política tal como se guarda (MOD-H10a). Inmutable.
 * @param policy lo que consulta el clasificador
 * @param corpus mapa del corpus, su hash y el golden pareado
 * @param origin versión de la que nace, motivo y ADMIN
 * @param createdAt cuándo se guardó, null antes de guardarse */
public record PolicyRecord(PolicyVersion policy, Corpus corpus, Origin origin, Instant createdAt) {

  /** @param hash SHA-256 del mapa del corpus (ata los exámenes)
   * @param policy severidad por categoría del corpus
   * @param categoryMap categoría del corpus a categoría del proveedor
   * @param goldenVersion versión del golden pareada */
  public record Corpus(
      String hash,
      Map<String, ModerationSeverity> policy,
      Map<String, String> categoryMap,
      int goldenVersion) {

    /** Copia inmutable de los mapas. */
    public Corpus {
      policy = Map.copyOf(policy);
      categoryMap = Map.copyOf(categoryMap);
    }
  }

  /** @param parentVersion versión de la que nace, null en la primera
   * @param reason motivo del cambio
   * @param actor ADMIN que lo hizo */
  public record Origin(Integer parentVersion, String reason, UUID actor) {
  }

  /** @return número de versión */
  public int version() {
    return (int) policy.version();
  }
}

package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Persistencia de la siembra demo del Golden Set institucional. Aísla el SQL
 * directo (no hay servicio de dominio que cree Golden Sets de plataforma) para
 * que la siembra no lo cargue y el acceso a datos tenga sus propios tests. */
@Repository
public class InstitutionalGoldenSetSeedRepository {
  /** Acceso JDBC a la base del servicio. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam acceso JDBC a la base del servicio */
  public InstitutionalGoldenSetSeedRepository(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** Toma el lock que serializa la siembra entre instancias que arrancan a la vez.
   * @param lockKey clave del lock */
  public void lockSeeding(String lockKey) {
    jdbc.queryForList("select pg_advisory_xact_lock(hashtext(?))", lockKey);
  }

  /** @param organization organización dueña de la familia
   * @param name nombre de la familia
   * @return true si la organización ya tiene una familia PLATFORM con ese nombre */
  public boolean platformFamilyExists(UUID organization, String name) {
    Integer count = jdbc.queryForObject(
        "select count(*) from llm.golden_set_families where scope='PLATFORM' and organization_id=?"
            + " and name=?",
        Integer.class, organization, name);
    return count != null && count > 0;
  }

  /** Crea una familia PLATFORM publicada con sus casos.
   * @param organization organización dueña de la familia
   * @param name nombre de la familia
   * @param actor autor de sistema
   * @param cases casos ya serializados a JSON
   * @return la versión publicada creada */
  public UUID createPublishedPlatformFamily(UUID organization, String name, UUID actor,
      List<SeedCase> cases) {
    UUID family = UUID.randomUUID();
    UUID version = UUID.randomUUID();
    jdbc.update("insert into llm.golden_set_families (id, scope, course_id, name, created_by_user_id,"
        + " organization_id) values (?, 'PLATFORM', null, ?, ?, ?)", family, name, actor, organization);
    jdbc.update("insert into llm.golden_set_versions (id, family_id, version_no, state, revision,"
        + " created_by_user_id, published_at) values (?, ?, 1, 'PUBLISHED', 1, ?, now())",
        version, family, actor);
    for (int order = 0; order < cases.size(); order++) {
      var item = cases.get(order);
      jdbc.update("insert into llm.golden_set_cases (id, golden_set_version_id, case_order,"
          + " review_state, transcript, challenge_context, author, reference_scores) values"
          + " (?, ?, ?, 'REVIEWED', cast(? as jsonb), cast(? as jsonb), 'DEMO', cast(? as jsonb))",
          UUID.randomUUID(), version, order, item.transcriptJson(), item.contextJson(),
          item.scoresJson());
    }
    return version;
  }

  /** Caso demo ya serializado a JSON.
   * @param transcriptJson transcripción de la conversación
   * @param contextJson consigna del desafío
   * @param scoresJson referencia por dimensión */
  public record SeedCase(String transcriptJson, String contextJson, String scoresJson) { }
}

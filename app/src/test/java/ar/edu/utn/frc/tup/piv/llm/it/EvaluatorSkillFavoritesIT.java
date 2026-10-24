package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.VersionedSkillRepository;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * IT E2E de favoritos: la baja debe responder 204 y eliminar también el historial de visibilidad,
 * que referencia al favorito con {@code ON DELETE RESTRICT} (V104). Cubre los dos endpoints de
 * baja vigentes: el versionado y el legacy por {@code skillKey}.
 */
class EvaluatorSkillFavoritesIT extends AbstractIntegrationIT {

  private static final String SKILL_KEY = "code_quality";

  @Autowired VersionedSkillRepository versioned;

  @Test
  void versionedUnfavoriteRemovesHistoryAndReturnsNoContent() throws Exception {
    UUID versionId = seededVersion();
    versioned.addFavorite(TEACHER, versionId, false, "req-favorite", "trace-favorite");
    UUID favoriteId = favoriteId(versionId);

    mvc.perform(humanTeacher(
            delete("/api/llm/evaluator-skill-versions/{id}/favorite", versionId)))
        .andExpect(status().isNoContent());

    assertThat(countFavorites(TEACHER)).isZero();
    assertThat(countHistory(favoriteId)).isZero();
  }

  @Test
  void legacyUnfavoriteRemovesHistoryAndReturnsNoContent() throws Exception {
    UUID versionId = seededVersion();
    versioned.addFavorite(TEACHER, versionId, false, "req-favorite", "trace-favorite");
    UUID favoriteId = favoriteId(versionId);

    mvc.perform(humanTeacher(delete("/api/llm/evaluator-skills/" + SKILL_KEY + "/favorite")))
        .andExpect(status().isNoContent());

    assertThat(countFavorites(TEACHER)).isZero();
    assertThat(countHistory(favoriteId)).isZero();
  }

  @AfterEach
  void cleanUp() {
    String versions = "select v.skill_version_id from llm.evaluator_skill_versions v"
        + " join llm.evaluator_skill_artifacts a on a.artifact_id=v.artifact_id"
        + " where a.skill_key='" + SKILL_KEY + "'";
    jdbc.update("delete from llm.evaluator_skill_favorite_visibility_history where favorite_id in"
        + " (select favorite_id from llm.evaluator_skill_version_favorites"
        + " where user_id=? and skill_version_id in (" + versions + "))", TEACHER);
    jdbc.update("delete from llm.evaluator_skill_version_favorites"
        + " where user_id=? and skill_version_id in (" + versions + ")", TEACHER);
  }

  private UUID seededVersion() {
    return jdbc.queryForObject(
        "select v.skill_version_id from llm.evaluator_skill_versions v"
            + " join llm.evaluator_skill_artifacts a on a.artifact_id=v.artifact_id"
            + " where a.skill_key=? and v.version_number=1",
        UUID.class, SKILL_KEY);
  }

  private UUID favoriteId(UUID versionId) {
    return jdbc.queryForObject("select favorite_id from llm.evaluator_skill_version_favorites"
        + " where user_id=? and skill_version_id=?", UUID.class, TEACHER, versionId);
  }

  private int countFavorites(UUID user) {
    Integer count = jdbc.queryForObject("select count(*) from llm.evaluator_skill_version_favorites"
        + " where user_id=?", Integer.class, user);
    return count == null ? 0 : count;
  }

  private int countHistory(UUID favoriteId) {
    Integer count = jdbc.queryForObject("select count(*) from"
        + " llm.evaluator_skill_favorite_visibility_history where favorite_id=?",
        Integer.class, favoriteId);
    return count == null ? 0 : count;
  }
}

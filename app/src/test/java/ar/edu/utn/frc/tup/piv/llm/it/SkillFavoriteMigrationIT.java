package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.VersionedSkillRepository;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/**
 * La migración de favoritos borra el favorito viejo y da de alta el nuevo: si el alta falla, la
 * baja tiene que revertirse (issue 234). Sin {@code @Transactional} en {@code migrateFavorite}, el
 * usuario se quedaba sin ninguno de los dos.
 */
class SkillFavoriteMigrationIT extends AbstractIntegrationIT {

  private static final String SKILL_KEY = "code_quality";

  @MockitoSpyBean
  private VersionedSkillRepository versions;

  @AfterEach
  void removeTeacherFavorites() {
    jdbc.update("delete from llm.evaluator_skill_favorite_visibility_history where favorite_id in"
        + " (select favorite_id from llm.evaluator_skill_version_favorites where user_id=?)",
        TEACHER);
    jdbc.update("delete from llm.evaluator_skill_version_favorites where user_id=?", TEACHER);
  }

  @Test
  void migrationKeepsTheOldFavoriteWhenTheNewOneCannotBeSaved() throws Exception {
    UUID versionId = jdbc.queryForObject(
        "select v.skill_version_id from llm.evaluator_skill_versions v"
            + " join llm.evaluator_skill_artifacts a on a.artifact_id = v.artifact_id"
            + " where a.skill_key = ? and v.version_number = 1",
        UUID.class, SKILL_KEY);
    versions.addFavorite(TEACHER, versionId, false, "req-migrate", "trace-migrate");
    doThrow(new IllegalStateException("insert failed"))
        .when(versions).addFavorite(eq(TEACHER), any(UUID.class), eq(true));

    mvc.perform(humanTeacher(post("/api/llm/evaluator-skills/{key}/favorites/migrate", SKILL_KEY)
            .param("from_skill_version_id", versionId.toString())
            .param("to_skill_version_id", versionId.toString())))
        .andExpect(status().is5xxServerError());

    assertThat(jdbc.queryForObject("select count(*) from llm.evaluator_skill_version_favorites"
        + " where user_id=? and skill_version_id=?", Integer.class, TEACHER, versionId))
        .isEqualTo(1);
    assertThat(jdbc.queryForObject("select count(*) from"
        + " llm.evaluator_skill_favorite_visibility_history h"
        + " join llm.evaluator_skill_version_favorites f on f.favorite_id=h.favorite_id"
        + " where f.user_id=? and f.skill_version_id=?", Integer.class, TEACHER, versionId))
        .isEqualTo(1);
  }
}

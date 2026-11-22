package ar.edu.utn.frc.tup.piv.llm.support;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Fixtures de skills sobre el versionado (artefacto + versiones): la tabla legacy
 * {@code llm.evaluator_skills} ya no existe desde V309.
 */
public final class SkillFixtures {

  /** Hash válido (64 hex) para versiones de prueba. */
  public static final String HASH = "0".repeat(64);

  private SkillFixtures() {
  }

  /**
   * Inserta solo el artefacto con sus metadatos.
   *
   * @param jdbc acceso JDBC de la prueba
   * @param artifactId identificador del artefacto
   * @param key clave de la skill
   * @param name nombre visible
   * @param description descripción
   * @param organizationId organización dueña, o null para catálogo institucional
   */
  public static void insertArtifact(JdbcTemplate jdbc, UUID artifactId, String key, String name,
      String description, UUID organizationId) {
    jdbc.update("insert into llm.evaluator_skill_artifacts (artifact_id, skill_key, artifact_type,"
        + " name, description, tool_type, visibility, organization_id)"
        + " values (?, ?, 'MARKDOWN', ?, ?, 'STATIC_ANALYSIS', 'PUBLIC', ?)",
        artifactId, key, name, description, organizationId);
  }

  /**
   * Inserta un artefacto con su versión 1 publicada.
   *
   * @param jdbc acceso JDBC de la prueba
   * @param key clave de la skill
   * @param name nombre visible
   * @param description descripción
   * @param organizationId organización dueña, o null para catálogo institucional
   * @param content instrucción de la versión 1
   * @return identificador de la versión 1
   */
  public static UUID insertSkill(JdbcTemplate jdbc, String key, String name, String description,
      UUID organizationId, String content) {
    UUID artifact = UUID.randomUUID();
    insertArtifact(jdbc, artifact, key, name, description, organizationId);
    UUID version = UUID.randomUUID();
    jdbc.update("insert into llm.evaluator_skill_versions (skill_version_id, artifact_id,"
        + " version_number, content_markdown, content_hash, state, created_by_user_id)"
        + " values (?, ?, 1, ?, ?, 'AVAILABLE', ?)",
        version, artifact, content, HASH, UUID.randomUUID());
    return version;
  }

  /**
   * Borra una skill de prueba con sus dependientes directos (versiones, adjuntos,
   * favoritos, etiquetas y auditorías de clonado).
   *
   * @param jdbc acceso JDBC de la prueba
   * @param key clave de la skill
   */
  public static void deleteSkill(JdbcTemplate jdbc, String key) {
    String versions = "select v.skill_version_id from llm.evaluator_skill_versions v"
        + " join llm.evaluator_skill_artifacts a on a.artifact_id = v.artifact_id"
        + " where a.skill_key = ?";
    jdbc.update("delete from llm.evaluator_skill_clone_audits where origin_skill_version_id in ("
        + versions + ") or clone_skill_version_id in (" + versions + ")", key, key);
    jdbc.update("delete from llm.evaluator_skill_attachments where skill_version_id in (" + versions + ")", key);
    jdbc.update("delete from llm.evaluator_skill_catalog_courses where skill_version_id in (" + versions + ")", key);
    jdbc.update("delete from llm.evaluator_skill_version_tags where skill_version_id in (" + versions + ")", key);
    jdbc.update("delete from llm.evaluator_skill_version_favorites where skill_version_id in (" + versions + ")", key);
    jdbc.update("update llm.evaluator_skill_versions set source_skill_version_id = null"
        + " where skill_version_id in (" + versions + ")", key);
    jdbc.update("delete from llm.evaluator_skill_versions where skill_version_id in (" + versions + ")", key);
    jdbc.update("delete from llm.evaluator_skill_artifacts where skill_key = ?", key);
  }
}

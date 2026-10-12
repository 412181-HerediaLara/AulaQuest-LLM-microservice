package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** Persistencia de las skills de evaluador habilitadas por curso. */
@Repository
public class EvaluatorSkillRepository {
  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam plantilla JDBC del datasource propio del servicio. */
  public EvaluatorSkillRepository(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** Lista el catálogo completo de skills del evaluador.
   * @return el catálogo, ordenado por clave. */
  public List<EvaluatorSkill> listCatalog() {
    return jdbc.query(
        """
        select skill_key, name, description, tool_type, system_instruction, enabled_by_default
        from llm.evaluator_skills
        order by skill_key
        """,
        (rs, row) ->
            new EvaluatorSkill(
                rs.getString("skill_key"),
                rs.getString("name"),
                rs.getString("description"),
                rs.getString("tool_type"),
                rs.getString("system_instruction"),
                rs.getBoolean("enabled_by_default")));
  }

  /** Lista las skills del catálogo con su estado de activación efectivo en el
   * curso.
   * @param courseId curso a consultar.
   * @return las skills con su estado de activación, ordenadas por clave. */
  public List<CourseSkillView> findCourseSkills(UUID courseId) {
    return jdbc.query(
        """
        select s.skill_key, s.name, s.description, s.tool_type, s.system_instruction,
               coalesce(c.is_active, s.enabled_by_default) as is_active
        from llm.evaluator_skills s
        left join llm.course_evaluator_skills c on c.skill_key = s.skill_key and c.course_id = ?
        order by s.skill_key
        """,
        (rs, row) ->
            new CourseSkillView(
                rs.getString("skill_key"),
                rs.getString("name"),
                rs.getString("description"),
                rs.getString("tool_type"),
                rs.getString("system_instruction"),
                rs.getBoolean("is_active")),
        courseId);
  }

  /** Lista las skills efectivamente activas para el curso (según override del
   * curso o default del catálogo).
   * @param courseId curso a consultar.
   * @return las skills activas del curso, ordenadas por clave. */
  public List<EvaluatorSkill> findActiveByCourse(UUID courseId) {
    return jdbc.query(
        """
select s.skill_key, s.name, s.description, s.tool_type, s.system_instruction, s.enabled_by_default
from llm.evaluator_skills s
left join llm.course_evaluator_skills c on c.skill_key = s.skill_key and c.course_id = ?
where coalesce(c.is_active, s.enabled_by_default) = true
order by s.skill_key
""",
        (rs, row) ->
            new EvaluatorSkill(
                rs.getString("skill_key"),
                rs.getString("name"),
                rs.getString("description"),
                rs.getString("tool_type"),
                rs.getString("system_instruction"),
                rs.getBoolean("enabled_by_default")),
        courseId);
  }

  /** Lista solo las claves de las skills activas del curso.
   * @param courseId curso a consultar.
   * @return las claves de las skills activas del curso. */
  public List<String> findActiveSkillKeysByCourse(UUID courseId) {
    return findActiveByCourse(courseId).stream().map(EvaluatorSkill::skillKey).toList();
  }

  /** Guarda la versión del conjunto de skills con la que corre una corrida.
   * @param runId corrida de calibración.
   * @param version huella del conjunto de skills activas del curso. */
  public void saveRunSkillsVersion(UUID runId, String version) {
    jdbc.update("update llm.calibration_runs set skills_version = ? where id = ?", version, runId);
  }

  /** Lee la versión de skills con la que corrió una corrida.
   * @param runId corrida de calibración.
   * @return la versión, o vacío si no se registró. */
  public Optional<String> findRunSkillsVersion(UUID runId) {
    List<String> found =
        jdbc.query(
            "select skills_version from llm.calibration_runs where id = ?",
            (rs, row) -> rs.getString("skills_version"),
            runId);
    return found.isEmpty() ? Optional.empty() : Optional.ofNullable(found.get(0));
  }

  /** Toma un lock de transacción sobre las skills del curso, para que dos
   * cambios del mismo curso no se mezclen. La clave lleva prefijo para no
   * chocar con otros locks. Se libera al cerrar la transacción.
   * @param courseId curso cuyas skills se van a cambiar. */
  public void lockCourse(UUID courseId) {
    jdbc.queryForList(
        "select pg_advisory_xact_lock(hashtextextended(?, 0))",
        "llm:evaluator-skills:" + courseId);
  }

  /** Reemplaza el estado de activación de todas las skills del catálogo para el
   * curso.
   * @param courseId curso a actualizar.
   * @param activeKeys claves de las skills que deben quedar activas */
  @Transactional
  public void updateCourseSkills(UUID courseId, Collection<String> activeKeys) {
    var catalog = listCatalog();
    Set<String> activeSet = activeKeys != null ? new HashSet<>(activeKeys) : Set.of();
    for (var skill : catalog) {
      boolean active = activeSet.contains(skill.skillKey());
      jdbc.update(
          """
insert into llm.course_evaluator_skills (course_id, skill_key, is_active, updated_at)
values (?, ?, ?, now())
on conflict (course_id, skill_key) do update set is_active = excluded.is_active, updated_at = now()
""",
          courseId,
          skill.skillKey(),
          active);
    }
  }

  /** Verifica que todas las claves dadas existan en el catálogo de skills.
   * @param keys claves a verificar, o {@code null}/vacío.
   * @return true si todas existen (o si {@code keys} es nulo/vacío) */
  public boolean allKeysExist(Collection<String> keys) {
    if (keys == null || keys.isEmpty()) {
      return true;
    }
    var catalogKeys =
        listCatalog().stream().map(EvaluatorSkill::skillKey).collect(Collectors.toSet());
    return catalogKeys.containsAll(keys);
  }

  /** @param skillKey clave única de la skill.
   * @param name nombre visible de la skill.
   * @param description descripción de la skill.
   * @param toolType tipo de herramienta que implementa la skill.
   * @param systemInstruction instrucción de sistema asociada a la skill.
   * @param enabledByDefault si la skill está habilitada por defecto */
  public record EvaluatorSkill(
      String skillKey,
      String name,
      String description,
      String toolType,
      String systemInstruction,
      boolean enabledByDefault) { }

  /** @param skillKey clave única de la skill.
   * @param name nombre visible de la skill.
   * @param description descripción de la skill.
   * @param toolType tipo de herramienta que implementa la skill.
   * @param systemInstruction instrucción de sistema asociada a la skill.
   * @param isActive si la skill está activa para el curso. */
  public record CourseSkillView(
      String skillKey,
      String name,
      String description,
      String toolType,
      String systemInstruction,
      boolean isActive) { }
}

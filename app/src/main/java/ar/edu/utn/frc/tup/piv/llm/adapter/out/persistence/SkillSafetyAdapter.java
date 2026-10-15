package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillSafetyPort;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Adaptador que implementa {@link SkillSafetyPort} consultando el estado real
 * de la versión de la skill en {@code llm.evaluator_skill_versions}.
 */
@Component
public final class SkillSafetyAdapter implements SkillSafetyPort {

  /** Solo las versiones explícitamente disponibles son seguras. */
  private static final Set<String> SAFE_STATES = Set.of("AVAILABLE");

  /** Acceso JDBC a la base del servicio. */
  private final JdbcTemplate jdbc;

  /**
   * @param jdbcParam plantilla JDBC del datasource
   */
  public SkillSafetyAdapter(JdbcTemplate jdbcParam) {
    this.jdbc = Objects.requireNonNull(jdbcParam, "jdbc is required");
  }

  @Override
  public boolean isSkillSafe(UUID skillVersionId) {
    if (skillVersionId == null) {
      return false;
    }
    String sql = "select state from llm.evaluator_skill_versions where skill_version_id = ?";
    Optional<String> stateOpt = jdbc.query(
        sql,
        (rs, rowNum) -> rs.getString("state"),
        skillVersionId)
        .stream()
        .findFirst();

    if (stateOpt.isEmpty()) {
      return false;
    }
    String state = stateOpt.get().toUpperCase(java.util.Locale.ROOT);
    return SAFE_STATES.contains(state);
  }
}

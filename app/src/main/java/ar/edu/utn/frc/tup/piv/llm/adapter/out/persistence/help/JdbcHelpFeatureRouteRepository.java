package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.help;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpFeatureRoutePort;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudience;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Repositorio JDBC de rutas de pantalla de las guías. */
@Repository
public class JdbcHelpFeatureRouteRepository implements HelpFeatureRoutePort {

  /** Plantilla JDBC. */
  private final JdbcTemplate jdbc;

  /**
   * @param jdbcParam plantilla JDBC
   */
  public JdbcHelpFeatureRouteRepository(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** {@inheritDoc} Ruta guardada de una guía, por audiencia y título normalizado. */
  @Override
  public Optional<String> findByTitleKey(HelpAudience audience, String titleKey) {
    return jdbc.query(
        "SELECT route FROM llm.help_feature_routes WHERE audience = ? AND title_key = ?",
        (rs, i) -> rs.getString("route"), audience.name(), titleKey).stream().findFirst();
  }

  /** {@inheritDoc} Todas las rutas guardadas de una audiencia. */
  @Override
  public List<Stored> findAll(HelpAudience audience) {
    return jdbc.query(
        "SELECT title_key, feature_title, feature_number, route FROM llm.help_feature_routes "
            + "WHERE audience = ? ORDER BY title_key",
        (rs, i) -> new Stored(rs.getString("title_key"), rs.getString("feature_title"),
            rs.getString("feature_number"), rs.getString("route")),
        audience.name());
  }

  /** {@inheritDoc} Inserta o actualiza cada ruta por (audiencia, título normalizado). */
  @Override
  public void upsertAll(HelpAudience audience, List<Stored> entries, UUID userId) {
    for (Stored entry : entries) {
      jdbc.update(
          "INSERT INTO llm.help_feature_routes "
              + "(audience, title_key, feature_title, feature_number, route, updated_by) "
              + "VALUES (?, ?, ?, ?, ?, ?) "
              + "ON CONFLICT (audience, title_key) DO UPDATE SET feature_title = EXCLUDED.feature_title, "
              + "feature_number = EXCLUDED.feature_number, route = EXCLUDED.route, "
              + "updated_by = EXCLUDED.updated_by, updated_at = now()",
          audience.name(), entry.titleKey(), entry.featureTitle(), entry.featureNumber(), entry.route(), userId);
    }
  }

  /** {@inheritDoc} Inserta cada ruta solo si no hay una guardada para ese título. */
  @Override
  public void insertIfAbsent(HelpAudience audience, List<Stored> entries, UUID userId) {
    for (Stored entry : entries) {
      jdbc.update(
          "INSERT INTO llm.help_feature_routes "
              + "(audience, title_key, feature_title, feature_number, route, updated_by) "
              + "VALUES (?, ?, ?, ?, ?, ?) ON CONFLICT (audience, title_key) DO NOTHING",
          audience.name(), entry.titleKey(), entry.featureTitle(), entry.featureNumber(), entry.route(), userId);
    }
  }

  /** {@inheritDoc} Borra la ruta de una guía. */
  @Override
  public int delete(HelpAudience audience, String titleKey) {
    return jdbc.update(
        "DELETE FROM llm.help_feature_routes WHERE audience = ? AND title_key = ?", audience.name(), titleKey);
  }
}

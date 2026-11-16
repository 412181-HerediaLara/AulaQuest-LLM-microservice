package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.functiongate.FunctionModePort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.FunctionMode;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Modo vigente de cada función, leído de la política (ADR-032). */
@Repository
public class FunctionModeRepository implements FunctionModePort {
  /** Columna con el instante de la última modificación. */
  private static final int UPDATED_AT_COLUMN = 3;

  /** JDBC access. */
  private final JdbcTemplate jdbc;

  /**
   * Creates the repository.
   *
   * @param jdbcTemplate JDBC access
   */
  public FunctionModeRepository(JdbcTemplate jdbcTemplate) {
    this.jdbc = jdbcTemplate;
  }

  /** {@inheritDoc} */
  @Override
  public Optional<Entry> find(UUID organization, ModelFunction function) {
    return jdbc.query("select mode, updated_by, updated_at from llm.function_availability_policy "
        + "where organization_id=? and function=? and mode is not null", (rs, row) -> new Entry(function,
            FunctionMode.valueOf(rs.getString(1)), rs.getObject(2, UUID.class),
            rs.getTimestamp(UPDATED_AT_COLUMN).toInstant()), organization,
        function.name().toLowerCase(Locale.ROOT)).stream().findFirst();
  }
}

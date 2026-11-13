package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.functiongate.FunctionModePort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.FunctionMode;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Organization-scoped function mode storage. */
@Repository
public class FunctionModeRepository implements FunctionModePort {
  /** Result column holding the update instant. */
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
    return jdbc.query("select mode, updated_by, updated_at from llm.function_mode "
        + "where organization_id=? and function=?", (rs, row) -> new Entry(function,
            FunctionMode.valueOf(rs.getString(1)), rs.getObject(2, UUID.class),
            rs.getTimestamp(UPDATED_AT_COLUMN).toInstant()), organization, key(function)).stream().findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public Entry save(UUID organization, ModelFunction function, FunctionMode mode, UUID actor) {
    return jdbc.queryForObject("insert into llm.function_mode "
        + "(organization_id,function,mode,updated_by,updated_at) values (?,?,?,?,now()) "
        + "on conflict (organization_id,function) do update set mode=excluded.mode, "
        + "updated_by=excluded.updated_by,updated_at=excluded.updated_at returning updated_at",
        (rs, row) -> new Entry(function, mode, actor, rs.getTimestamp(1).toInstant()),
        organization, key(function), mode.name(), actor);
  }

  private String key(ModelFunction function) {
    return function.name().toLowerCase(Locale.ROOT);
  }
}

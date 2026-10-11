package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.model.AiModelPrice;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiModelPricePort;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Precios por modelo ({@code llm.ai_model_price}), editables sin tocar el código. */
@Repository
public class AiModelPriceRepository implements AiModelPricePort {
  /** Precio más reciente cuya vigencia ya comenzó. */
  private static final String EFFECTIVE_SQL =
      "select usd_per_1k_input, usd_per_1k_output from llm.ai_model_price"
          + " where provider = ? and model = ? and effective_from <= ?"
          + " order by effective_from desc limit 1";

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam acceso JDBC */
  public AiModelPriceRepository(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** {@inheritDoc} */
  @Override
  public Optional<AiModelPrice> findEffective(String provider, String model, Instant at) {
    return jdbc
        .query(
            EFFECTIVE_SQL,
            (rs, row) ->
                new AiModelPrice(rs.getBigDecimal("usd_per_1k_input"), rs.getBigDecimal("usd_per_1k_output")),
            provider,
            model,
            Timestamp.from(at))
        .stream()
        .findFirst();
  }
}

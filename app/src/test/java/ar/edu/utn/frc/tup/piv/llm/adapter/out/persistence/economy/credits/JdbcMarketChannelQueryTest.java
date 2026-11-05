package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.credits;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.MarketChannelPort.OrderView;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.transaction.PlatformTransactionManager;

/** The benchmark must exercise the query sent to JDBC, independent of Java formatting. */
class JdbcMarketChannelQueryTest {
  @Test
  void benchmarkBuyerOrderQueryMatchesTheActualJdbcQueryAndParameterOrder() throws Exception {
    var jdbc = mock(JdbcTemplate.class);
    var channel = new JdbcMarketChannel(jdbc, mock(PlatformTransactionManager.class));
    UUID organization = UUID.randomUUID();
    assertThat(channel.order(organization, "synthetic-market", "order:1")).isEmpty();
    var sql = ArgumentCaptor.forClass(String.class);
    verify(jdbc).query(sql.capture(), ArgumentMatchers.<RowMapper<OrderView>>any(),
        eq(organization), eq("synthetic-market"), eq("order:1"));
    String source = Files.readString(Path.of("..", "docs", "registro", "evidencia-b8-rendimiento", "queries.sql"));
    String benchmark = source.split("-- name: global", 2)[0].replace("-- name: buyer-order", "").trim();
    assertThat(benchmark).endsWith(";");
    assertThat(normalize(sql.getValue())).isEqualTo(normalize(benchmark.substring(0, benchmark.length() - 1)));
  }

  private static String normalize(String sql) {
    return sql.replaceAll("\\s+", " ").trim();
  }
}

package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.AiModelPriceRepository;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallCostCalculator;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.transaction.annotation.Transactional;

/**
 * V277 loads the list price of the models production uses. The script is replayed inside the test
 * transaction because other ITs wipe the shared price table; nothing reaches a deployed server.
 */
@Transactional
class ProductionModelPriceMigrationIT extends AbstractIntegrationIT {
  private static final String OPENAI_COMPATIBLE = "openai-compatible";
  private static final String PRICED_MODELS =
      "(provider='openai-compatible' and model in ('deepseek-v4.1-flash','qwen3.8-flash',"
          + "'muse-spark-1.3-contributor','deepseek-v4.1-flash-free','qwen/qwen3.8-27b'))"
          + " or (provider='gemini' and model='gemini-3.5-flash-lite')";

  @Autowired private AiModelPriceRepository prices;
  @Autowired private AiCallCostCalculator calculator;

  @Test
  void pricesTheProductionModelsAndKeepsTheFreeModelAtExactlyZero() throws IOException {
    jdbc.update("delete from llm.ai_model_price where " + PRICED_MODELS);
    String script = migrationScript();

    jdbc.execute(script);
    jdbc.execute(script);

    assertThat(jdbc.queryForObject("select count(*) from llm.ai_model_price where " + PRICED_MODELS,
        Integer.class)).isEqualTo(6);
    // El script fija effective_from = now() con el reloj de la base y la vigencia se consulta con el de la
    // JVM. Si el contenedor va unos milisegundos adelantado, el precio todavía "no rige" y el test fallaba
    // de forma intermitente. Se corre la vigencia hacia atrás (dentro de la transacción del test) para
    // comprobar los precios, que es lo que carga la migración.
    jdbc.update("update llm.ai_model_price set effective_from = effective_from - interval '1 minute' where "
        + PRICED_MODELS);
    var paid = prices.findEffective(OPENAI_COMPATIBLE, "deepseek-v4.1-flash", Instant.now()).orElseThrow();
    assertThat(paid.usdPer1kInput()).isEqualByComparingTo("0.000300");
    assertThat(paid.usdPer1kOutput()).isEqualByComparingTo("0.001200");
    assertThat(calculator.cost(OPENAI_COMPATIBLE, "deepseek-v4.1-flash", 1_000_000, 1_000_000))
        .isEqualByComparingTo("1.50");
    assertThat(prices.findEffective(OPENAI_COMPATIBLE, "deepseek-v4.1-flash-free", Instant.now()))
        .isPresent();
    assertThat(calculator.cost(OPENAI_COMPATIBLE, "deepseek-v4.1-flash-free", 1_000_000, 1_000_000))
        .isEqualByComparingTo("0");
    assertThat(calculator.cost("gemini", "gemini-3.5-flash-lite", 1_000_000, 1_000_000))
        .isEqualByComparingTo("2.80");
  }

  @Test
  void leavesAPriceThatAnEnvironmentAlreadyHasUntouched() throws IOException {
    String model = "qwen/qwen3.8-27b";
    jdbc.update("delete from llm.ai_model_price where provider=? and model=?", OPENAI_COMPATIBLE, model);
    jdbc.update("insert into llm.ai_model_price(provider,model,usd_per_1k_input,usd_per_1k_output,effective_from)"
        + " values (?,?,0.000700,0.003000,'2026-10-03T00:00:00Z')", OPENAI_COMPATIBLE, model);

    jdbc.execute(migrationScript());

    assertThat(jdbc.queryForObject("select count(*) from llm.ai_model_price where provider=? and model=?",
        Integer.class, OPENAI_COMPATIBLE, model)).isEqualTo(1);
    var kept = prices.findEffective(OPENAI_COMPATIBLE, model, Instant.now()).orElseThrow();
    assertThat(kept.usdPer1kInput()).isEqualByComparingTo("0.000700");
    assertThat(kept.usdPer1kOutput()).isEqualByComparingTo("0.003000");
  }

  private static String migrationScript() throws IOException {
    return new ClassPathResource("db/migration/V277__ai_model_price_production_models.sql")
        .getContentAsString(StandardCharsets.UTF_8);
  }
}

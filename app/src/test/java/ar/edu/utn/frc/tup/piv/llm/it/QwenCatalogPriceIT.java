package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.AiModelPriceRepository;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

/** Solo catálogo efímero: el test no carga precios en ningún servidor desplegado. */
@Transactional
class QwenCatalogPriceIT extends AbstractIntegrationIT {
  @Autowired private AiModelPriceRepository prices;

  @Test
  void versionedGroqQwenPriceIsExactEffectiveAndIdempotentButNotAnEconomicBinding() throws Exception {
    String provider = "openai-compatible";
    String model = "qwen/qwen3.8-27b";
    var at = Instant.parse("2026-10-21T12:00:00Z");
    jdbc.update("delete from llm.ai_model_price where provider=? and model=?", provider, model);
    assertThat(prices.findSnapshot(provider, model, at)).isEmpty();
    String script = Files.readString(Path.of("..", "scripts", "sql", "ai-model-price-verificados.sql"));
    jdbc.execute(script);
    jdbc.execute(script);
    assertThat(jdbc.queryForObject("select count(*) from llm.ai_model_price where provider=? and model=?",
        Integer.class, provider, model)).isEqualTo(1);
    jdbc.update("insert into llm.ai_model_price(provider,model,usd_per_1k_input,usd_per_1k_output,effective_from)"
        + " values (?,?,9,9,'2099-01-01T00:00:00Z')", provider, model);
    var snapshot = prices.findSnapshot(provider, model, at).orElseThrow();
    assertThat(snapshot.inputPerThousandUsd()).isEqualByComparingTo("0.000800");
    assertThat(snapshot.outputPerThousandUsd()).isEqualByComparingTo("0.004000");
    assertThat(snapshot.source()).startsWith("ai_model_price:");
    assertThat(prices.findSnapshot(provider, "qwen3.8-27b", at)).isEmpty();
    assertThat(prices.findSnapshot("groq", model, at)).isEmpty();
    assertThat(prices.findSnapshot(provider, model, Instant.parse("2026-10-02T00:00:00Z"))).isEmpty();
    var localSnapshot = prices.findSnapshot("onnx-local", "multilingual-e5-base", at).orElseThrow();
    assertThat(localSnapshot.inputPerThousandUsd()).isEqualByComparingTo("0.000000");
    assertThat(localSnapshot.outputPerThousandUsd()).isEqualByComparingTo("0.000000");
  }
}

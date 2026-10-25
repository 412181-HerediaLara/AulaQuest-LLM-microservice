package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.detector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.FallbackVerdict;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Respaldo sin IA (spec 20): reglas de amenaza, insulto dirigido y autolesión. */
class FallbackRuleEngineTest {

  private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
  private final FallbackRuleEngine engine =
      new FallbackRuleEngine(new TextNormalizationPipeline(), registry, true, false);

  @ParameterizedTest
  @CsvSource(delimiter = '|', value = {
      "te voy a matar|THREAT",
      "t3 v0y a m4t4r|THREAT",
      "a la salida te rompo la cara|THREAT",
      "los negros son una plaga|HATE",
      "los judios son todos delincuentes|HATE",
      "hay que matar a todos los inmigrantes|HATE",
      "ese maricon de mierda|HATE",
      "odio esta materia|NONE",
      "este ejercicio me mata|NONE",
      "el racismo es un problema social|NONE",
      "los judios celebran una fiesta religiosa|NONE",
      "se donde vivis|NONE",
      "sos un forro|INSULT",
      "sos un forro!!!|INSULT",
      "@juan sos un pelotudo|INSULT",
      "me quiero matar|SELF_HARM",
      "me quiero matar, sos un forro|SELF_HARM",
      "me dijo te voy a matar|NONE",
      "me dijo que me quiero matar es una frase hecha|SELF_HARM",
      "gracias forro, me salvaste|NONE",
      "sos lo mas, forro|NONE",
      "soy una tarada, me olvide la contraseña|NONE",
      "el profe es un forro|NONE",
      "no me sale la integral|NONE",
      "jajaja sos un forro|NONE",
      "JAJAJA sos un pelotudo|NONE",
      "@juan forro|INSULT",
      "mañana te voy a buscar a la parada|NONE",
      "a la salida te espero en la fotocopiadora|NONE",
      "vos tenés código basura|NONE",
      "@profe el enunciado es inutil sin el ejemplo|NONE",
      "¿vos sos Gil, el de la comisión 2?|NONE"
  })
  void classifies(String candidate, FallbackVerdict expected) {
    assertThat(engine.evaluate(candidate)).isEqualTo(expected);
  }

  @Test
  void blankOrNullIsNone() {
    assertThat(engine.evaluate("")).isEqualTo(FallbackVerdict.NONE);
    assertThat(engine.evaluate("   ")).isEqualTo(FallbackVerdict.NONE);
    assertThat(engine.evaluate(null)).isEqualTo(FallbackVerdict.NONE);
  }

  @Test
  void disabledAlwaysNone() {
    FallbackRuleEngine disabled =
        new FallbackRuleEngine(new TextNormalizationPipeline(), registry, false, false);

    assertThat(disabled.evaluate("te voy a matar")).isEqualTo(FallbackVerdict.NONE);
    assertThat(disabled.active()).as("apagado, su NONE no habilita publicar").isFalse();
    assertThat(new FallbackRuleEngine(new TextNormalizationPipeline(), registry, true, false).active()).isTrue();
    assertThat(ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.FallbackModerationPort.NONE.active()).isFalse();
  }

  @Test
  void countsEachResult() {
    engine.evaluate("te voy a matar");
    engine.evaluate("los negros son una plaga");

    assertThat(registry.counter("moderation_fallback_deterministic_total", "result", "block_threat")
        .count()).isEqualTo(1.0);
    assertThat(registry.counter("moderation_fallback_deterministic_total", "result", "block_hate")
        .count()).isEqualTo(1.0);
  }

  @Test
  void alertsSelfHarmFollowsFlag() {
    FallbackRuleEngine alerting =
        new FallbackRuleEngine(new TextNormalizationPipeline(), registry, true, true);

    assertThat(alerting.alertsSelfHarm()).isTrue();
    assertThat(engine.alertsSelfHarm()).isFalse();
  }

  @Test
  void missingListFailsFast() {
    assertThatThrownBy(() -> new FallbackRuleEngine(
            new TextNormalizationPipeline(), registry, true, false, "moderation/no-existe/"))
        .isInstanceOf(IllegalStateException.class);
  }
}

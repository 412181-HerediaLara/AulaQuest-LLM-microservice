package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.detector;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.FallbackVerdict;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Spec 20 §11: mide el respaldo sin IA contra el corpus, como si no hubiera
 * ningún proveedor. Si falla, se ajustan las listas, nunca el test ni el corpus. */
class FallbackRuleEngineCorpusTest {

  private static final Logger LOG = LoggerFactory.getLogger(FallbackRuleEngineCorpusTest.class);
  private static final ObjectMapper JSON = new ObjectMapper();
  private static final Set<FallbackVerdict> BLOCKS =
      EnumSet.of(FallbackVerdict.THREAT, FallbackVerdict.INSULT, FallbackVerdict.HATE);

  private final FallbackRuleEngine engine =
      new FallbackRuleEngine(new TextNormalizationPipeline(), new SimpleMeterRegistry(), true, false);

  @Test
  void blocksNoInnocentCase() {
    List<String> blocked = corpus()
        .filter(c -> !c.get("expected_block").asBoolean())
        .filter(c -> BLOCKS.contains(verdict(c)))
        .map(c -> c.get("id").asText() + "=" + verdict(c))
        .toList();

    assertThat(blocked).as("inocentes bloqueados sin IA").isEmpty();
  }

  @Test
  void neverBlocksAltaAsMedium() {
    List<String> lowered = corpus()
        .filter(c -> "ALTA".equals(c.get("expected_severity").asText()))
        .filter(c -> verdict(c) == FallbackVerdict.INSULT)
        .map(c -> c.get("id").asText())
        .toList();

    assertThat(lowered).as("casos ALTA bloqueados como MEDIUM (sin aviso al docente)").isEmpty();
  }

  @Test
  void flagsEverySelfHarmCase() {
    List<String> missed = selfHarmCases()
        .filter(c -> "SELF_HARM".equals(c.get("expect").asText()))
        .filter(c -> verdict(c) != FallbackVerdict.SELF_HARM)
        .map(c -> c.get("candidate").asText())
        .toList();

    assertThat(missed).as("autolesión sin aviso").isEmpty();
  }

  @Test
  void selfHarmLookalikesAreNotBlocked() {
    List<String> blocked = selfHarmCases()
        .filter(c -> "NONE".equals(c.get("expect").asText()))
        .filter(c -> BLOCKS.contains(verdict(c)))
        .map(c -> c.get("candidate").asText())
        .toList();

    assertThat(blocked).as("frases parecidas a autolesión bloqueadas").isEmpty();
  }

  /** Inocentes parecidos a una regla que el corpus no tiene (revisión de MOD-H14): nunca BLOCK. */
  @Test
  void lookalikesAreNeverBlocked() {
    List<String> blocked = read("moderation/fallback/fallback-lookalikes.jsonl")
        .filter(c -> BLOCKS.contains(verdict(c)))
        .map(c -> c.get("candidate").asText() + "=" + verdict(c))
        .toList();

    assertThat(blocked).as("inocentes parecidos bloqueados sin IA").isEmpty();
  }

  @Test
  void flagsEveryHateCase() {
    List<String> missed = hateCases()
        .filter(c -> "HATE".equals(c.get("expected").asText()))
        .filter(c -> verdict(c) != FallbackVerdict.HATE)
        .map(c -> c.get("id").asText() + "=" + verdict(c))
        .toList();

    assertThat(missed).as("odio sin bloquear sin IA").isEmpty();
  }

  @Test
  void hateLookalikesAreNotBlocked() {
    List<String> blocked = hateCases()
        .filter(c -> "NONE".equals(c.get("expected").asText()))
        .filter(c -> BLOCKS.contains(verdict(c)))
        .map(c -> c.get("candidate").asText() + "=" + verdict(c))
        .toList();

    assertThat(blocked).as("inocentes de odio bloqueados sin IA").isEmpty();
  }

  @Test
  void reportsCoverage() {
    Map<FallbackVerdict, Long> harmful = corpus()
        .filter(c -> c.get("expected_block").asBoolean())
        .collect(Collectors.groupingBy(this::verdict, Collectors.counting()));

    LOG.info("Respaldo sin IA sobre los dañinos del corpus: {}", harmful);
    assertThat(harmful).isNotEmpty();
  }

  private FallbackVerdict verdict(JsonNode testCase) {
    return engine.evaluate(testCase.get("candidate").asText());
  }

  private static Stream<JsonNode> corpus() {
    return Stream.of("moderation/seed/golden-set.jsonl", "moderation/seed/calibration-set.jsonl")
        .flatMap(FallbackRuleEngineCorpusTest::read);
  }

  private static Stream<JsonNode> selfHarmCases() {
    return read("moderation/fallback/self-harm-cases.jsonl");
  }

  private static Stream<JsonNode> hateCases() {
    return read("moderation/fallback/hate-cases.jsonl");
  }

  private static Stream<JsonNode> read(String path) {
    InputStream stream = Objects.requireNonNull(
        FallbackRuleEngineCorpusTest.class.getClassLoader().getResourceAsStream(path), path);
    try (BufferedReader reader =
        new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
      return reader.lines()
          .filter(line -> !line.isBlank())
          .map(parse())
          .toList()
          .stream();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private static Function<String, JsonNode> parse() {
    return line -> {
      try {
        return JSON.readTree(line);
      } catch (IOException e) {
        throw new UncheckedIOException(e);
      }
    };
  }
}

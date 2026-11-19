package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleViolation;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.GoldenSetLevelCoverage;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Bundles escritos por un agente siguiendo el paquete del docente, sin tocarlos a mano: cada uno debe pasar el
 * validador único sin errores y cada dimensión debe traer los tres niveles (bajo, medio y alto). Los avisos se
 * permiten y se registran.
 */
class AgentProducedBundlesTest {

  private static final Logger LOG = LoggerFactory.getLogger(AgentProducedBundlesTest.class);
  private static final ObjectMapper MAPPER = new ObjectMapper();

  @ParameterizedTest
  @ValueSource(strings = {"a", "b", "c", "d", "e"})
  void agentProducedBundleValidatesWithoutErrors(String caso) throws IOException {
    JsonNode bundle = MAPPER.readTree(read("/bundle/agent-runs/" + caso + ".json"));

    var result = RubricBundleValidator.validateAny(bundle);

    LOG.info("Caso {}: avisos del validador {}", caso, result.warnings());
    assertThat(result.errors()).as("caso %s", caso).isEmpty();
    assertThat(result.valid()).as("caso %s", caso).isTrue();
    assertThat(result.v2().dimensions()).as("caso %s", caso).allSatisfy(d -> {
      assertThat(d.anchors()).as("niveles de %s", d.key()).isNotNull();
      assertThat(d.anchors().low()).as("nivel bajo de %s", d.key()).isNotNull();
      assertThat(d.anchors().medium()).as("nivel medio de %s", d.key()).isNotNull();
      assertThat(d.anchors().high()).as("nivel alto de %s", d.key()).isNotNull();
    });
  }

  @Test
  void theSixCaseBundleCoversEveryCriterionWithTwoCasesPerLevelAndNoCoverageWarnings() throws IOException {
    JsonNode bundle = MAPPER.readTree(read("/bundle/agent-runs/e.json"));

    var result = RubricBundleValidator.validateAny(bundle);

    assertThat(result.errors()).isEmpty();
    assertThat(result.v2().goldenCases()).hasSize(6);
    assertThat(result.warnings()).extracting(BundleViolation::code)
        .doesNotContain(GoldenSetLevelCoverage.CODE, GoldenSetLevelCoverage.INCOMPLETE);
  }

  @Test
  void aBundleWithoutKindNorChallengeIdLoadsAgainstTheChallengeTheTeacherChose() throws IOException {
    java.util.UUID chosen = java.util.UUID.randomUUID();
    var file = (com.fasterxml.jackson.databind.node.ObjectNode) MAPPER.readTree(
        read("/bundle/rubric-bundle-v2-challenge.json"));
    file.remove("kind");
    file.remove("challenge_id");

    var resolved = BundleTargetResolver.resolve(file, ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleTarget
        .challenge(chosen));
    var result = RubricBundleValidator.validateAny(resolved.bundle());

    assertThat(resolved.errors()).isEmpty();
    assertThat(result.errors()).isEmpty();
    assertThat(result.v2().kind()).isEqualTo(ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleKind.CHALLENGE);
    assertThat(result.v2().challengeId()).isEqualTo(chosen);
  }

  @Test
  void aBundleWithAnotherChallengeIdIsNotLoadedAgainstTheChosenOne() throws IOException {
    JsonNode file = MAPPER.readTree(read("/bundle/rubric-bundle-v2-challenge.json"));

    var resolved = BundleTargetResolver.resolve(file, ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleTarget
        .challenge(java.util.UUID.randomUUID()));

    assertThat(resolved.errors()).extracting(BundleViolation::code).containsExactly("BUNDLE_TARGET_MISMATCH");
  }

  @Test
  void anOldBundleWithTheRightChallengeIdKeepsWorkingWithTheChosenTarget() throws IOException {
    JsonNode file = MAPPER.readTree(read("/bundle/rubric-bundle-v2-challenge.json"));
    java.util.UUID same = java.util.UUID.fromString(file.get("challenge_id").asText());

    var resolved = BundleTargetResolver.resolve(file, ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleTarget
        .challenge(same));

    assertThat(resolved.errors()).isEmpty();
    assertThat(RubricBundleValidator.validateAny(resolved.bundle()).errors()).isEmpty();
  }

  private static String read(String path) {
    try (InputStream in = AgentProducedBundlesTest.class.getResourceAsStream(path)) {
      if (in == null) {
        throw new IllegalStateException("No existe el recurso " + path);
      }
      return new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}

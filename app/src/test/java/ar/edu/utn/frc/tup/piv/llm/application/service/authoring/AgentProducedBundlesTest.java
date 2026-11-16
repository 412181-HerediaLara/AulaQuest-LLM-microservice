package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Bundles escritos por un agente siguiendo el paquete del docente, sin tocarlos a mano: cada uno debe pasar el
 * validador único sin errores. Los avisos se permiten y se registran.
 */
class AgentProducedBundlesTest {

  private static final Logger LOG = LoggerFactory.getLogger(AgentProducedBundlesTest.class);
  private static final ObjectMapper MAPPER = new ObjectMapper();

  @ParameterizedTest
  @ValueSource(strings = {"a", "b", "c", "d"})
  void agentProducedBundleValidatesWithoutErrors(String caso) throws IOException {
    JsonNode bundle = MAPPER.readTree(read("/bundle/agent-runs/" + caso + ".json"));

    var result = RubricBundleValidator.validateAny(bundle);

    LOG.info("Caso {}: avisos del validador {}", caso, result.warnings());
    assertThat(result.errors()).as("caso %s", caso).isEmpty();
    assertThat(result.valid()).as("caso %s", caso).isTrue();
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

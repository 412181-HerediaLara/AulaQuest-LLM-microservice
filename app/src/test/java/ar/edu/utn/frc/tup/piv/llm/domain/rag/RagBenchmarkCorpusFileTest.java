package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.InputStream;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Valida el corpus sintético de benchmarking embebido en los tests: contiene
 * al menos 40 casos (30 con respuesta esperada y 10 de abstención), todas sus
 * referencias documentales resuelven y las páginas esperadas existen.
 *
 * <p>Criterio de promoción a corpus real de cátedra (tarea #4000): mantener
 * ≥30 casos con respuesta repartidos en los tres temas y ≥10 de abstención, y
 * reemplazar este borrador (`status: DRAFT_PENDING_CATEDRA`) por el validado.
 */
class RagBenchmarkCorpusFileTest {
  /** Cantidad total mínima de casos que exige la historia. */
  private static final int MIN_TOTAL = 40;

  /** Cantidad mínima de casos con respuesta esperada. */
  private static final int MIN_ANSWER = 30;

  /** Cantidad mínima de casos de abstención. */
  private static final int MIN_ABSTENTION = 10;

  /** Estado esperado mientras la cátedra no valide el corpus. */
  private static final String DRAFT_STATUS = "DRAFT_PENDING_CATEDRA";

  @Test
  void theCorpusFileMeetsTheVolumeAndCoherenceRequirements() throws Exception {
    JsonNode root;
    try (InputStream in =
        getClass().getClassLoader().getResourceAsStream("rag-benchmark-corpus.json")) {
      assertThat(in).as("el corpus debe existir en test/resources").isNotNull();
      root = new ObjectMapper().readTree(in);
    }

    assertThat(root.get("status").asText()).isEqualTo(DRAFT_STATUS);
    assertThat(root.get("version").asInt()).isGreaterThanOrEqualTo(1);

    Map<String, Set<Integer>> pagesByDocument = new HashMap<>();
    Set<String> documentKeys = new HashSet<>();
    for (JsonNode document : root.get("documents")) {
      String key = document.get("key").asText();
      documentKeys.add(key);
      Set<Integer> pages = new HashSet<>();
      assertThat(document.get("chunks")).isNotEmpty();
      for (JsonNode chunk : document.get("chunks")) {
        pages.add(chunk.get("pageNumber").asInt());
      }
      pagesByDocument.put(key, pages);
    }
    assertThat(documentKeys).isNotEmpty();

    int answer = 0;
    int abstention = 0;
    for (JsonNode item : root.get("cases")) {
      if (item.get("expectAbstention").asBoolean()) {
        abstention++;
        continue;
      }
      answer++;
      if (item.hasNonNull("expectedDocumentKey")) {
        String key = item.get("expectedDocumentKey").asText();
        assertThat(documentKeys).contains(key);
        if (item.hasNonNull("expectedPageNumber")) {
          assertThat(pagesByDocument.get(key))
              .as("la página esperada debe existir entre los chunks de %s", key)
              .contains(item.get("expectedPageNumber").asInt());
        }
      } else {
        assertThat(item.hasNonNull("expectedDocumentName"))
            .as("un caso con respuesta debe referenciar un documento")
            .isTrue();
      }
    }

    assertThat(root.get("cases").size()).isGreaterThanOrEqualTo(MIN_TOTAL);
    assertThat(answer).isGreaterThanOrEqualTo(MIN_ANSWER);
    assertThat(abstention).isGreaterThanOrEqualTo(MIN_ABSTENTION);
  }
}

package ar.edu.utn.frc.tup.piv.llm.provider.onnx;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.EmbeddingInputType;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderEmbeddingRequest;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

/** Corre contra el modelo real solo si se indica dónde está (no se versiona:
 * pesa cientos de MB). Ver ADR-023 para descargarlo. */
@EnabledIfEnvironmentVariable(named = "LLM_ONNX_LOCAL_MODEL_PATH", matches = ".+")
class OnnxTextEmbedderRealModelTest {
  private static final String MODEL = "multilingual-e5-base";

  @Test
  void producesSemanticallyUsefulVectorsOf768Dimensions() {
    var adapter =
        new OnnxLocalProviderAdapter(
            new OnnxLocalSettings(MODEL, "query:", "passage:"),
            new OnnxTextEmbedder(
                Path.of(System.getenv("LLM_ONNX_LOCAL_MODEL_PATH")),
                Path.of(System.getenv("LLM_ONNX_LOCAL_TOKENIZER_PATH"))));
    var credential = new ProviderCredentialMaterial("onnx-local", Map.of(), Map.of());

    var query =
        adapter.embed(credential, new ProviderEmbeddingRequest(MODEL,
            List.of("¿Cómo se busca una clave en un árbol binario de búsqueda?"),
            EmbeddingInputType.QUERY)).vectors().get(0);
    var passages =
        adapter.embed(credential, new ProviderEmbeddingRequest(MODEL,
            List.of(
                "En un árbol binario de búsqueda, cada nodo tiene claves menores a la izquierda y"
                    + " mayores a la derecha, así que la búsqueda descarta una rama por paso.",
                "La fotosíntesis convierte la luz solar en energía química dentro de los"
                    + " cloroplastos."),
            EmbeddingInputType.DOCUMENT));

    assertThat(query).hasSize(768);
    assertThat(passages.vectors()).hasSize(2);
    assertThat(passages.inputTokens()).isPositive();
    assertThat(cosine(query, passages.vectors().get(0)))
        .isGreaterThan(cosine(query, passages.vectors().get(1)));
  }

  @Test
  void aThreadCapDoesNotChangeTheVectors() {
    Path model = Path.of(System.getenv("LLM_ONNX_LOCAL_MODEL_PATH"));
    Path tokenizer = Path.of(System.getenv("LLM_ONNX_LOCAL_TOKENIZER_PATH"));
    var unbounded = new OnnxTextEmbedder(model, tokenizer);
    var bounded = new OnnxTextEmbedder(model, tokenizer, 2);
    List<String> texts =
        List.of(
            "passage: Un microservicio es dueño exclusivo de su base de datos.",
            "passage: El RAG indexa el material del curso por fragmentos.");

    var expected = unbounded.embedAll(texts);
    var actual = bounded.embedAll(texts);

    assertThat(bounded.bounded()).isTrue();
    assertThat(unbounded.bounded()).isFalse();
    assertThat(actual.inputTokens()).isEqualTo(expected.inputTokens());
    for (int i = 0; i < texts.size(); i++) {
      assertThat(cosine(actual.vectors().get(i), expected.vectors().get(i))).isGreaterThan(0.9999);
    }
  }

  private static double cosine(float[] a, float[] b) {
    double dot = 0;
    double na = 0;
    double nb = 0;
    for (int i = 0; i < a.length; i++) {
      dot += a[i] * b[i];
      na += a[i] * a[i];
      nb += b[i] * b[i];
    }
    return dot / (Math.sqrt(na) * Math.sqrt(nb));
  }
}

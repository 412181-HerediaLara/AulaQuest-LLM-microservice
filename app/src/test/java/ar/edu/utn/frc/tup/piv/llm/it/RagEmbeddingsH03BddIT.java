package ar.edu.utn.frc.tup.piv.llm.it;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.FakeEmbeddingAdapter;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagReindexService;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.RagQueryService;
import ar.edu.utn.frc.tup.piv.llm.configuration.EmbeddingPortProductionGuard;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.extension.ResponseDefinitionTransformerV2;
import com.github.tomakehurst.wiremock.http.ResponseDefinition;
import com.github.tomakehurst.wiremock.stubbing.ServeEvent;
import com.github.tomakehurst.wiremock.stubbing.StubMapping;
import java.io.ByteArrayOutputStream;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.mock.web.MockMultipartFile;

/**
 * LLM-EP09-H03 (Taiga #3952) — "Buscar en el material con embeddings reales a través del AI
 * Gateway", de punta a punta con el proveedor de embeddings simulado a nivel HTTP: el proveedor
 * openai-compatible real habla con un WireMock que responde {@code /v1/embeddings} con vectores
 * determinísticos que reflejan similitud. Nunca se llama a un proveedor real.
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class RagEmbeddingsH03BddIT extends AbstractIntegrationIT {
  private static final String DOWN_MARKER = "lotecaido";
  private static final WireMockServer PROVIDER =
      new WireMockServer(
          wireMockConfig()
              .bindAddress("127.0.0.1")
              .dynamicPort()
              .extensions(new ParaphraseAwareEmbeddings()));

  static {
    PROVIDER.start();
  }

  @Autowired RagQueryService ragQuery;
  @Autowired RagReindexService reindex;

  private final UUID cohort = UUID.randomUUID();

  @AfterAll
  static void stopProvider() {
    PROVIDER.stop();
  }

  /** La función embedding apunta al proveedor HTTP simulado (AbstractIntegrationIT la deja en fake). */
  @BeforeEach
  void assignTheHttpEmbeddingProvider() throws Exception {
    PROVIDER.resetAll();
    PROVIDER.stubFor(
        post(urlEqualTo("/v1/embeddings"))
            .withHeader("Authorization", containing("Bearer sk-simulada"))
            .willReturn(aResponse().withTransformers(ParaphraseAwareEmbeddings.NAME)));
    UUID credential = UUID.nameUUIDFromBytes("bdd-h03-openai".getBytes());
    UUID deployment = UUID.nameUUIDFromBytes("bdd-h03-openai-deployment".getBytes());
    var encrypted = crypto.encrypt("{\"apiKey\":\"sk-simulada\"}");
    jdbc.update(
        "insert into llm.provider_credentials (organization_id, id, provider_key, display_name, public_configuration,"
            + " encrypted_secrets, secret_nonce, secret_mask, created_by_user_id, state) values ('a0000000-0000-4000-8000-000000000001'::uuid, ?,"
            + " 'openai-compatible', 'simulado', ?::jsonb, ?, ?, 'sk-****', ?, 'ACTIVE') on conflict"
            + " (id) do update set public_configuration = excluded.public_configuration",
        credential,
        "{\"baseUrl\":\"http://127.0.0.1:" + PROVIDER.port() + "\"}",
        encrypted.value(),
        encrypted.nonce(),
        TEACHER);
    jdbc.update(
        "insert into llm.model_deployments (id, credential_id, provider_key, adapter_version,"
            + " model_id, model_version, capabilities, evaluator_state) values (?, ?,"
            + " 'openai-compatible', '1', 'text-embedding-sim', 'v1', '{}'::jsonb, 'CANDIDATE') on"
            + " conflict (id) do nothing",
        deployment,
        credential);
    jdbc.update(
        "update llm.function_model_config set model_deployment_id = ? where function = 'embedding'",
        deployment);
  }

  // ------------------------------------------------------------------ Escenarios

  @Test
  @Order(1)
  @DisplayName("1. Una pregunta con otras palabras recupera la página esperada en el top-3")
  void consultaParafraseadaRecuperaLaPaginaEsperada() throws Exception {
    JsonNode document =
        upload(
            pdf(
                "Unidad 3. Un árbol AVL es un árbol binario de búsqueda balanceado: después de"
                    + " insertar un elemento se aplican rotaciones para mantener la altura.",
                "Unidad 7. La fotosíntesis convierte la luz solar en energía química dentro de los"
                    + " cloroplastos de las hojas de las plantas verdes.",
                "Unidad 9. El protocolo TCP garantiza la entrega ordenada de paquetes mediante"
                    + " acuses de recibo, ventanas deslizantes y retransmisiones.",
                "Unidad 4. La recursión resuelve un problema dividiéndolo en subproblemas más"
                    + " pequeños hasta llegar a un caso base que corta la llamada.",
                "Unidad 11. El modelo relacional organiza los datos en tablas con filas, columnas,"
                    + " claves primarias y claves foráneas entre las tablas."));
    assertThat(document.path("pending_reindex_chunks").asInt()).isZero();

    List<DocumentChunk> top3 =
        ragQuery.retrieveCohortContext(
            cohort, "¿Cómo se reequilibra un AVL cuando le agrego un nodo?", 3, false);

    assertThat(top3).isNotEmpty();
    assertThat(top3.get(0).pageNumber()).isEqualTo(1);
    assertThat(top3.get(0).similarityScore()).isGreaterThan(top3.get(top3.size() - 1).similarityScore());
  }

  @Test
  @Order(2)
  @DisplayName("2. Con el proveedor caído al subir un PDF, la indexación es parcial y los pendientes"
      + " se ven en el estado de la fuente")
  void proveedorCaidoDejaIndexacionParcialYPendientesVisibles() throws Exception {
    StubMapping down =
        PROVIDER.stubFor(
            post(urlEqualTo("/v1/embeddings"))
                .atPriority(1)
                .withRequestBody(containing(DOWN_MARKER))
                .willReturn(aResponse().withStatus(503)));
    String[] topics = {
      "pilas", "colas", "listas enlazadas", "arboles binarios", "grafos dirigidos", "tablas hash",
      "ordenamiento por mezcla", "busqueda binaria", "programacion dinamica", "algoritmos voraces",
      "recursion de cola", "complejidad asintotica", "montículos", "tries de prefijos",
      "conjuntos disjuntos", "backtracking", "divide y venceras", "caminos minimos",
      "arboles de expansion", "flujo maximo"};
    String[] pages = new String[topics.length];
    for (int i = 0; i < pages.length; i++) {
      // Contenido distinto por página: el sanitizer de la ingesta descarta fragmentos casi iguales.
      pages[i] =
          "Capitulo " + (i + 1) + " sobre " + topics[i] + ": definicion, operaciones tipicas,"
              + " costo de cada operacion y un ejemplo resuelto de " + topics[i] + " paso a paso"
              + (i >= 16 ? " " + DOWN_MARKER : "") + ".";
    }

    JsonNode document = upload(pdf(pages));

    assertThat(document.path("chunk_count").asInt()).isEqualTo(20);
    assertThat(document.path("pending_reindex_chunks").asInt()).isEqualTo(4);
    JsonNode listed = listDocuments().get(0);
    assertThat(listed.path("pending_reindex_chunks").asInt()).isEqualTo(4);

    // Cuando el proveedor vuelve, el reindexado completa los pendientes.
    PROVIDER.removeStub(down);
    while (reindex.reindexNextBatch() > 0) {
      // un lote por vuelta
    }
    assertThat(listDocuments().get(0).path("pending_reindex_chunks").asInt()).isZero();
  }

  @Test
  @Order(3)
  @DisplayName("3. En un perfil productivo sin adaptador real, el arranque falla con mensaje claro")
  void perfilProductivoSinAdaptadorRealNoArranca() {
    new ApplicationContextRunner()
        .withUserConfiguration(FakeEmbeddingAdapter.class, EmbeddingPortProductionGuard.class)
        .run(context -> assertThat(context)
            .hasFailed()
            .getFailure()
            .hasMessageContaining("No hay un EmbeddingPort configurado"));
  }

  // ------------------------------------------------------------------ Apoyo

  private JsonNode upload(byte[] pdf) throws Exception {
    return body(
        mvc.perform(
                TutorRagIT.cohortTeacher(
                        TutorRagIT.practice(
                            multipart("/api/llm/rag/documents")
                                .file(new MockMultipartFile(
                                    "file", "apunte.pdf", "application/pdf", pdf))),
                        cohort)
                    .param("course_cohort_id", cohort.toString())
                    .header("Idempotency-Key", UUID.randomUUID().toString()))
            .andExpect(status().isCreated()));
  }

  private JsonNode listDocuments() throws Exception {
    return body(
        mvc.perform(
                TutorRagIT.cohortTeacher(TutorRagIT.practice(get("/api/llm/rag/documents")), cohort)
                    .param("course_cohort_id", cohort.toString()))
            .andExpect(status().isOk()));
  }

  private static byte[] pdf(String... pages) throws Exception {
    try (PDDocument document = new PDDocument();
        ByteArrayOutputStream out = new ByteArrayOutputStream()) {
      PDType1Font font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
      for (String text : pages) {
        PDPage page = new PDPage();
        document.addPage(page);
        try (PDPageContentStream content = new PDPageContentStream(document, page)) {
          content.beginText();
          content.setFont(font, 9);
          content.newLineAtOffset(40, 700);
          content.showText(text);
          content.endText();
        }
      }
      document.save(out);
      return out.toByteArray();
    }
  }

  /**
   * Embeddings simulados que reflejan similitud (feature hashing): se normaliza el texto, se
   * descartan palabras vacías, los sinónimos se llevan a una raíz común y cada raíz de 6 letras suma
   * 1 en la dimensión {@code hash mod 768}. Dos textos que comparten raíces o sinónimos quedan con
   * coseno alto; temas distintos, cerca de 0. Determinístico: mismo texto, mismo vector.
   */
  static final class ParaphraseAwareEmbeddings implements ResponseDefinitionTransformerV2 {
    static final String NAME = "paraphrase-aware-embeddings";
    private static final int DIMENSIONS = 768;
    private static final Pattern NON_LETTERS = Pattern.compile("[^a-z]+");
    private static final Pattern DIACRITICS = Pattern.compile("\\p{M}+");
    private static final Set<String> STOPWORDS =
        Set.of("un", "una", "el", "la", "los", "las", "de", "del", "se", "que", "en", "y", "a",
            "cuando", "le", "lo", "con", "por", "para", "como", "es", "mas", "al", "su", "sus");
    private static final Map<String, String> SYNONYMS =
        Map.of(
            "reequilibra", "balance", "reequilibrar", "balance", "balanceado", "balance",
            "balancear", "balance", "agrego", "insert", "agregar", "insert", "insertar", "insert",
            "anado", "insert");
    private final ObjectMapper json = new ObjectMapper();

    @Override
    public String getName() {
      return NAME;
    }

    @Override
    public boolean applyGlobally() {
      return false;
    }

    @Override
    public ResponseDefinition transform(ServeEvent serveEvent) {
      try {
        JsonNode input = json.readTree(serveEvent.getRequest().getBodyAsString()).path("input");
        List<Map<String, Object>> data = new ArrayList<>();
        int tokens = 0;
        for (int i = 0; i < input.size(); i++) {
          String text = input.get(i).asText();
          tokens += text.split("\\s+").length;
          data.add(Map.of("index", i, "embedding", vector(text)));
        }
        return ResponseDefinition.okForJson(
            Map.of("data", data, "usage", Map.of("prompt_tokens", tokens)));
      } catch (Exception exception) {
        return ResponseDefinition.badRequest(null);
      }
    }

    static float[] vector(String text) {
      String normalized =
          DIACRITICS.matcher(Normalizer.normalize(text.toLowerCase(), Normalizer.Form.NFD))
              .replaceAll("");
      float[] vector = new float[DIMENSIONS];
      Arrays.stream(NON_LETTERS.split(normalized))
          .filter(word -> word.length() > 1 && !STOPWORDS.contains(word))
          .map(word -> SYNONYMS.getOrDefault(word, word))
          .map(word -> word.length() > 6 ? word.substring(0, 6) : word)
          .forEach(stem -> vector[Math.floorMod(stem.hashCode(), DIMENSIONS)] += 1f);
      vector[DIMENSIONS - 1] += 0.01f; // nunca un vector nulo
      return vector;
    }
  }
}

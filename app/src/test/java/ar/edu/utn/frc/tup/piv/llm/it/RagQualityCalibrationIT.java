package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagBenchmarkRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagDocumentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.service.EmbeddingInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagBenchmarkService;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagBenchmarkReport;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagBenchmarkRun;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.VectorStorePort;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * HU #3999 con embeddings reales (ONNX local, ADR-023) sobre el corpus de Lara: corre el runner de
 * benchmarking con varios umbrales y deja la tabla de calibración en docs/ (#4005), y genera el
 * reporte de la última corrida con la política vigente (#4006).
 *
 * <p>Se activa a mano porque necesita el modelo (no versionado); en {@code ./mvnw verify} queda
 * salteado y no abre un contexto extra:
 *
 * <pre>
 * LLM_ONNX_LOCAL_MODEL_PATH=~/models/multilingual-e5-base/model_quantized.onnx \
 * LLM_ONNX_LOCAL_TOKENIZER_PATH=~/models/multilingual-e5-base/tokenizer.json \
 * ./mvnw -pl app -am verify -Dtest=NoUnit -Dsurefire.failIfNoSpecifiedTests=false \
 *   -Dit.test=RagQualityCalibrationIT -Djacoco.skip=true
 * </pre>
 */
@EnabledIfEnvironmentVariable(named = "LLM_ONNX_LOCAL_MODEL_PATH", matches = ".+")
@DisplayName("#3999 — Calidad del RAG con embeddings reales (calibración y reporte)")
class RagQualityCalibrationIT extends AbstractIntegrationIT {

  /** Documento generado con la tabla de calibración (#4005). */
  static final Path CALIBRATION_DOC =
      Path.of("..", "docs", "06-operacion-calidad-y-pruebas", "04-estado-de-implementacion", "ep-09",
          "calibracion-umbral.md");
  /** Reporte de la última corrida con la política vigente (#4006). */
  static final Path REPORT_DOC =
      Path.of("..", "docs", "06-operacion-calidad-y-pruebas", "04-estado-de-implementacion", "ep-09",
          "reporte-benchmark.md");
  /** top_k y min_chunks por defecto de V56: solo se calibra min_score. */
  static final int TOP_K = 8;
  static final int MIN_CHUNKS = 1;
  static final double FROM = 0.70;
  static final double TO = 0.92;
  static final double STEP = 0.01;

  @Autowired RagDocumentRepository documents;
  @Autowired VectorStorePort vectorStore;
  @Autowired EmbeddingInvocationService embeddings;
  @Autowired RagBenchmarkRepository benchmark;
  @Autowired RagBenchmarkService runner;
  @Autowired SupportPolicyPort supportPolicies;

  @DynamicPropertySource
  static void onnx(DynamicPropertyRegistry registry) {
    registry.add("llm.provider.onnx-local.enabled", () -> "true");
    registry.add("llm.provider.onnx-local.model-path", () -> System.getenv("LLM_ONNX_LOCAL_MODEL_PATH"));
    registry.add(
        "llm.provider.onnx-local.tokenizer-path", () -> System.getenv("LLM_ONNX_LOCAL_TOKENIZER_PATH"));
  }

  /** La base asigna embeddings al proveedor fake en cada test: acá se reasigna a onnx-local. */
  @BeforeEach
  void assignOnnxEmbeddings() {
    var encrypted = crypto.encrypt("{}");
    UUID credential = UUID.nameUUIDFromBytes("it-onnx-credential".getBytes(StandardCharsets.UTF_8));
    UUID deployment = UUID.nameUUIDFromBytes("it-onnx-deployment".getBytes(StandardCharsets.UTF_8));
    jdbc.update(
        "insert into llm.provider_credentials (organization_id, id, provider_key, display_name, public_configuration,"
            + " encrypted_secrets, secret_nonce, secret_mask, created_by_user_id, state) values ('a0000000-0000-4000-8000-000000000001'::uuid, ?,"
            + " 'onnx-local', 'onnx-local', '{}'::jsonb, ?, ?, 'local', ?, 'ACTIVE') on conflict (id) do"
            + " nothing",
        credential,
        encrypted.value(),
        encrypted.nonce(),
        TEACHER);
    jdbc.update(
        "insert into llm.model_deployments (id, credential_id, provider_key, adapter_version, model_id,"
            + " model_version, capabilities, evaluator_state) values (?, ?, 'onnx-local', '1',"
            + " 'multilingual-e5-base', 'v1', '{}'::jsonb, 'CANDIDATE') on conflict (id) do nothing",
        deployment,
        credential);
    jdbc.update(
        "insert into llm.function_model_config (organization_id, function, model_deployment_id, enabled, updated_at)"
            + " values ('a0000000-0000-4000-8000-000000000001'::uuid, 'embedding', ?, true, now()) on conflict (organization_id, function) do update set"
            + " model_deployment_id = excluded.model_deployment_id, enabled = true, updated_at = now()",
        deployment);
  }

  @Test
  @DisplayName("#4005 — Tabla de calibración del umbral de abstención sobre el corpus de prueba")
  void calibratesTheAbstentionThreshold() throws IOException {
    var corpus = RagBenchmarkCorpusFixture.load(json, documents, vectorStore, embeddings, benchmark);
    List<RagThresholdCalibration> rows = new ArrayList<>();
    for (double score = FROM; score <= TO + 1e-9; score += STEP) {
      double minScore = BigDecimal.valueOf(score).setScale(2, RoundingMode.HALF_UP).doubleValue();
      var run = runner.execute(corpus.cohort(), new SupportPolicy(minScore, TOP_K, MIN_CHUNKS));
      rows.add(RagThresholdCalibration.of(minScore, corpus.cases(), run));
    }

    Files.writeString(CALIBRATION_DOC, RagThresholdCalibrationReport.markdown(corpus, rows, LocalDate.now()));

    assertThat(rows).isNotEmpty();
    assertThat(rows.get(0).abstentionCases()).isEqualTo(corpus.abstentionCases());
  }

  @Test
  @DisplayName("#4006 — Reporte de la última corrida con la política vigente")
  void writesTheReportOfTheLastRun() throws IOException {
    // Política vigente = defaults de V56 (los ITs restauran estos valores al terminar).
    jdbc.update(
        "update llm.rag_support_settings set min_score = -1, top_k = 8, min_chunks = 1,"
            + " exclude_suspect_chunks = false where organization_id = 'a0000000-0000-4000-8000-000000000001'");
    var corpus = RagBenchmarkCorpusFixture.load(json, documents, vectorStore, embeddings, benchmark);
    SupportPolicy policy = supportPolicies.current();

    RagBenchmarkRun run = runner.execute(corpus.cohort(), null);

    String report =
        RagBenchmarkReport.markdown(
            run,
            corpus.cases(),
            new RagBenchmarkReport.Context(
                commit(),
                policy,
                "`rag-benchmark-corpus.json` (" + corpus.status() + ", sintético) con embeddings"
                    + " `multilingual-e5-base` (ONNX local)"));
    Files.writeString(REPORT_DOC, report);

    assertThat(report).contains("## KPIs de EP-09", "## Consultas fallidas");
    assertThat(run.totalCases()).isEqualTo(corpus.cases().size());
  }

  /** @return el commit corto del checkout, o "desconocido" si git no está disponible */
  static String commit() {
    try {
      Process git = new ProcessBuilder("git", "rev-parse", "--short", "HEAD").start();
      String sha = new String(git.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
      return git.waitFor() == 0 && !sha.isBlank() ? sha : "desconocido";
    } catch (IOException | InterruptedException failure) {
      Thread.currentThread().interrupt();
      return "desconocido";
    }
  }

  static String percent(BigDecimal ratio) {
    return ratio.multiply(BigDecimal.valueOf(100)).setScale(1, RoundingMode.HALF_UP).toPlainString()
        .replace('.', ',') + " %";
  }

  static String score(double value) {
    return String.format(Locale.ROOT, "%.2f", value);
  }
}

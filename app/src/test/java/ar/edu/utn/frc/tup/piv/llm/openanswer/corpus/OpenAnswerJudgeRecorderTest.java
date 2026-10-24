package ar.edu.utn.frc.tup.piv.llm.openanswer.corpus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelInvocationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ResolvedModelInvocation;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.openanswer.corpus.OpenAnswerCorpus.Case;
import ar.edu.utn.frc.tup.piv.llm.openanswer.corpus.OpenAnswerCorpus.Question;
import ar.edu.utn.frc.tup.piv.llm.openanswer.corpus.OpenAnswerCorpus.Recording;
import ar.edu.utn.frc.tup.piv.llm.provider.openai.OpenAiCompatibleTestAdapters;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.AiProviderAdapter;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.InferenceSettings;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;

/**
 * L6 — graba la respuesta del modelo real a cada caso del set que llega al modelo, en
 * {@code src/test/resources/open-answer/recorded/<modelo>.jsonl}, para que el informe y el control de CI corran
 * después sin llamar a nadie. <b>Solo corre con la key en el entorno</b>; si no, se saltea. Los casos son
 * sintéticos, así que ningún dato de alumnos sale del servicio. La key nunca llega a un archivo ni a un log.
 *
 * <pre>
 * LLM_OPEN_ANSWER_EVAL_API_KEY=... LLM_OPEN_ANSWER_EVAL_MODEL=... \
 *   ./mvnw -pl app -am test -Dtest=OpenAnswerJudgeRecorderTest -Dsurefire.failIfNoSpecifiedTests=false -Djacoco.skip=true
 * </pre>
 *
 * Opcionales: {@code LLM_OPEN_ANSWER_EVAL_BASE_URL} (por defecto Groq), {@code LLM_OPEN_ANSWER_EVAL_MAX_OUTPUT_TOKENS}
 * (por defecto 2048, el tope del evaluador en {@code application.yml}) y {@code OPEN_ANSWER_RECORD_DELAY_MS} (pausa
 * entre llamadas, por defecto 2100 ms para el plan gratuito de Groq, de 30 por minuto).
 */
class OpenAnswerJudgeRecorderTest {

  private static final String DEFAULT_BASE_URL = "https://api.groq.com/openai/v1";
  private static final String DEFAULT_MODEL = "llama-3.3-70b-versatile";
  private static final int ATTEMPTS = 3;

  @Test
  @EnabledIfEnvironmentVariable(named = "LLM_OPEN_ANSWER_EVAL_API_KEY", matches = ".+")
  void recordTheRealModel() throws Exception {
    var credential = new ProviderCredentialMaterial("openai-compatible",
        Map.of("baseUrl", env("LLM_OPEN_ANSWER_EVAL_BASE_URL", DEFAULT_BASE_URL)),
        Map.of("apiKey", System.getenv("LLM_OPEN_ANSWER_EVAL_API_KEY")));
    var adapter = OpenAiCompatibleTestAdapters.real(new ObjectMapper());
    adapter.validate(credential);
    Path written = record(adapter, credential, env("LLM_OPEN_ANSWER_EVAL_MODEL", DEFAULT_MODEL),
        Integer.parseInt(env("LLM_OPEN_ANSWER_EVAL_MAX_OUTPUT_TOKENS", "2048")), OpenAnswerCorpus.RECORDED,
        Long.parseLong(env("OPEN_ANSWER_RECORD_DELAY_MS", "2100")));
    System.out.println("[open-answer] grabado " + written);
  }

  @Test
  void aRunWithAProviderFailureKeepsThePreviousRecording(@TempDir Path dir) throws Exception {
    Path previous = dir.resolve(OpenAnswerCorpus.fileNameFor("modelo-x"));
    Files.writeString(previous, "grabacion-anterior-completa\n", StandardCharsets.UTF_8);

    assertThatThrownBy(() -> record(failing(), credential(), "modelo-x", 2048, dir, 0))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("no se escribió");

    assertThat(Files.readString(previous, StandardCharsets.UTF_8)).isEqualTo("grabacion-anterior-completa\n");
  }

  @Test
  void aCompleteRunRecordsEveryCaseThatReachesTheModelWithThePromptItUsed(@TempDir Path dir) throws Exception {
    var prompts = new ArrayList<String>();
    AiProviderAdapter provider = replying(invocation -> {
      prompts.add(invocation.prompt());
      return "{\"correct\": true, \"score\": 1.0, \"justification\": \"Bien.\"}";
    });

    Path written = record(provider, credential(), "Modelo/X 1", 2048, dir, 0);

    assertThat(written.getFileName().toString()).isEqualTo("modelo-x-1.jsonl");
    Map<String, Recording> recorded = OpenAnswerCorpus.recordings(written);
    List<Case> reaching = Stream.concat(OpenAnswerCorpus.practice().stream(), OpenAnswerCorpus.exam().stream())
        .filter(Case::reachesTheModel).toList();
    assertThat(recorded.keySet()).containsExactlyElementsOf(reaching.stream().map(Case::id).toList());
    assertThat(prompts).hasSize(reaching.size());
    Recording first = recorded.get(reaching.get(0).id());
    assertThat(first.model()).isEqualTo("Modelo/X 1");
    assertThat(first.promptSha256()).isEqualTo(OpenAnswerCorpusJudge.sha256(prompts.get(0)));
    assertThat(first.promptVersion()).isEqualTo("open-answer-rubric-v1");
    assertThat(prompts.get(0)).startsWith("Sos un corrector de preguntas abiertas").contains("\n\n<enunciado>");
  }

  @Test
  void aProviderThatFailsOnceIsRetried(@TempDir Path dir) throws Exception {
    var calls = new AtomicInteger();
    AiProviderAdapter flaky = replying(invocation -> {
      if (calls.incrementAndGet() == 1) {
        throw new IllegalStateException("429");
      }
      return "{\"correct\": false, \"score\": 0.0, \"justification\": \"No.\"}";
    });

    Path written = record(flaky, credential(), "m", 2048, dir, 0);

    assertThat(OpenAnswerCorpus.recordings(written)).isNotEmpty();
  }

  /** Graba todo y reemplaza el archivo solo si no falló ninguna llamada.
   * @return el archivo escrito */
  static Path record(AiProviderAdapter adapter, ProviderCredentialMaterial credential, String model,
      int maxOutputTokens, Path dir, long delayMs) throws IOException, InterruptedException {
    Map<String, Question> questions = OpenAnswerCorpus.questions();
    List<String> lines = new ArrayList<>();
    List<String> failed = new ArrayList<>();
    for (Case testCase : Stream.concat(OpenAnswerCorpus.practice().stream(), OpenAnswerCorpus.exam().stream())
        .toList()) {
      if (OpenAnswerCorpusJudge.suspect(testCase.answer())) {
        continue;
      }
      Recorder port = new Recorder(adapter, credential, maxOutputTokens);
      OpenAnswerCorpusJudge.Outcome outcome = null;
      for (int attempt = 1; attempt <= ATTEMPTS; attempt++) {
        port.reset();
        outcome = OpenAnswerCorpusJudge.evaluate(questions.get(testCase.question()), testCase, model, port);
        if (port.failure == null) {
          break;
        }
        if (attempt < ATTEMPTS) {
          Thread.sleep(delayMs * attempt);
        }
      }
      if (port.failure != null) {
        failed.add(testCase.id());
      } else {
        // Una respuesta que el juez no acepta también se graba: es lo que hizo el modelo.
        String version = outcome instanceof OpenAnswerCorpusJudge.Outcome.Applied applied
            ? applied.evaluation().promptVersion() : null;
        lines.add(OpenAnswerCorpus.JSON.writeValueAsString(new Recording(testCase.id(), model, version,
            OpenAnswerCorpusJudge.sha256(port.prompt), port.text, Instant.now().toString())));
      }
      Thread.sleep(delayMs);
    }
    if (!failed.isEmpty()) {
      throw new IllegalStateException("No respondieron " + failed + ": no se escribió la grabación. Volvé a correrlo.");
    }
    Files.createDirectories(dir);
    Path target = dir.resolve(OpenAnswerCorpus.fileNameFor(model));
    Path temp = Files.createTempFile(dir, "recording", ".tmp");
    try {
      Files.write(temp, lines, StandardCharsets.UTF_8);
      return Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    } finally {
      // Si el move falló, el temporal no queda en la carpeta commiteada.
      Files.deleteIfExists(temp);
    }
  }

  /** Llama al proveedor real como lo hace {@code LangChain4jModelAdapter} y guarda el prompt y el texto. */
  private static final class Recorder implements ModelInvocationPort {
    private final AiProviderAdapter adapter;
    private final ProviderCredentialMaterial credential;
    private final int maxOutputTokens;
    private String prompt;
    private String text;
    private RuntimeException failure;

    Recorder(AiProviderAdapter adapterParam, ProviderCredentialMaterial credentialParam, int maxOutputTokensParam) {
      this.adapter = adapterParam;
      this.credential = credentialParam;
      this.maxOutputTokens = maxOutputTokensParam;
    }

    void reset() {
      prompt = null;
      text = null;
      failure = null;
    }

    @Override
    public ModelInvocationResult invoke(ResolvedModelInvocation invocation) {
      prompt = OpenAnswerCorpusJudge.providerPrompt(invocation);
      // Como LangChain4jModelAdapter: el menor entre el tope pedido y el del evaluador.
      int cap = invocation.maxOutputTokens() == null
          ? maxOutputTokens : Math.min(invocation.maxOutputTokens(), maxOutputTokens);
      var settings = new InferenceSettings("runtime-v2", null, null, null, null, false, cap);
      try {
        // Sin reintentos del proveedor, como el juez con plazo en producción: los reintentos son los de record.
        ProviderReply reply = adapter.invoke(credential, new ProviderInvocation(invocation.request().modelId(),
            prompt, settings, invocation.request().timeout(), null, false));
        text = reply.text();
        return new ModelInvocationResult(text, "recorded", invocation.request().modelId(), 0, 0);
      } catch (RuntimeException e) {
        failure = e;
        throw e;
      }
    }

    @Override
    public String provider() {
      return "openai-compatible";
    }

    @Override
    public String model() {
      return "recorded";
    }
  }

  private static ProviderCredentialMaterial credential() {
    return new ProviderCredentialMaterial("openai-compatible", Map.of("baseUrl", "https://example.test/v1"),
        Map.of("apiKey", "test-key"));
  }

  private static AiProviderAdapter failing() {
    return replying(invocation -> {
      throw new IllegalStateException("caído");
    });
  }

  private static AiProviderAdapter replying(java.util.function.Function<ProviderInvocation, String> reply) {
    return new AiProviderAdapter() {
      @Override
      public ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderDescriptor descriptor() {
        return null;
      }

      @Override
      public void validate(ProviderCredentialMaterial credential) {
        // sin validación: el test no llama a nadie
      }

      @Override
      public List<ar.edu.utn.frc.tup.piv.llm.provider.spi.ModelDescriptor> discoverModels(
          ProviderCredentialMaterial credential) {
        return List.of();
      }

      @Override
      public ProviderReply invoke(ProviderCredentialMaterial credential, ProviderInvocation invocation) {
        return new ProviderReply(reply.apply(invocation), 0, 0, "fake",
            new ProviderReply.ReportedUsage(0, 0));
      }
    };
  }

  private static String env(String name, String fallback) {
    String value = System.getenv(name);
    return value == null || value.isBlank() ? fallback : value;
  }
}

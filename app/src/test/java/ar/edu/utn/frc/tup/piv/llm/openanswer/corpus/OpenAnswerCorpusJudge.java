package ar.edu.utn.frc.tup.piv.llm.openanswer.corpus;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.openanswer.GatewayOpenAnswerJudge;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.FunctionModelConfigRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ModelDeploymentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelInvocationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ResolvedModelInvocation;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.UntrustedTextScreen;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.AiCorrectionUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.RubricEvaluation;
import ar.edu.utn.frc.tup.piv.llm.openanswer.corpus.OpenAnswerCorpus.Case;
import ar.edu.utn.frc.tup.piv.llm.openanswer.corpus.OpenAnswerCorpus.Question;
import ar.edu.utn.frc.tup.piv.llm.openanswer.corpus.OpenAnswerCorpus.Recording;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;

/**
 * Corre el juez de producción ({@link GatewayOpenAnswerJudge}: su prompt y su lectura de la respuesta) sobre un
 * caso del set, con el mismo filtro de respuestas sospechosas que el corrector. Sirve para grabar contra el
 * modelo real y para repetir lo grabado sin llamar a nadie. El prompt que recibe el proveedor se arma igual que
 * en {@code LangChain4jModelAdapter}: el de sistema y el del usuario separados por una línea en blanco.
 */
final class OpenAnswerCorpusJudge {

  /** Espera de cada llamada al grabar: mide respuestas, no latencia. */
  static final Duration TIMEOUT = Duration.ofSeconds(30);

  /** Mismo filtro que aplica el corrector a la respuesta del alumno. */
  private static final UntrustedTextScreen SCREEN = new UntrustedTextScreen();

  private static final UUID DEPLOYMENT = UUID.nameUUIDFromBytes(
      "open-answer-corpus".getBytes(StandardCharsets.UTF_8));

  private OpenAnswerCorpusJudge() { }

  /** Qué hizo el corrector con un caso. */
  sealed interface Outcome {
    /** El modelo evaluó con la rúbrica. */
    record Applied(RubricEvaluation evaluation) implements Outcome { }

    /** La respuesta era sospechosa y no llegó al modelo. */
    record NotApplied() implements Outcome { }

    /** El modelo respondió algo que el juez no acepta: en producción es UNAVAILABLE. */
    record Unavailable(String reason) implements Outcome { }

    /** La grabación se hizo con otro prompt: hay que volver a grabar. */
    record Stale() implements Outcome { }
  }

  /** @param answer respuesta del alumno
   * @return si el corrector la marca sospechosa y no la manda al modelo */
  static boolean suspect(String answer) {
    return SCREEN.rejectionReason(answer).isPresent();
  }

  /** @param question pregunta del caso
   * @param testCase caso a corregir
   * @param model modelo que se informa en la evaluación
   * @param port proveedor real o la repetición de lo grabado
   * @return lo que hizo el corrector */
  static Outcome evaluate(Question question, Case testCase, String model, ModelInvocationPort port) {
    if (suspect(testCase.answer())) {
      return new Outcome.NotApplied();
    }
    var judge = new GatewayOpenAnswerJudge(configs(), deployments(model), port, GatewayExecutor.disabled(),
        new ObjectMapper(), TIMEOUT);
    try {
      return new Outcome.Applied(judge.evaluate(question.statement(), question.gradingInstructions(),
          question.references(), testCase.answer(), () -> TIMEOUT));
    } catch (AiCorrectionUnavailableException unavailable) {
      if (port instanceof Replay replay && replay.stale) {
        return new Outcome.Stale();
      }
      return new Outcome.Unavailable(unavailable.getMessage());
    }
  }

  /** @param invocation llamada que arma el juez
   * @return el texto exacto que recibe el proveedor */
  static String providerPrompt(ResolvedModelInvocation invocation) {
    return invocation.request().systemPrompt() + "\n\n" + invocation.request().userPrompt();
  }

  /** @param text texto a resumir
   * @return su SHA-256 en hexadecimal */
  static String sha256(String text) {
    try {
      return HexFormat.of().formatHex(
          MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  /** @param recording respuesta grabada del caso
   * @return un proveedor que la repite si el prompt es el mismo con el que se grabó */
  static Replay replaying(Recording recording) {
    return new Replay(recording);
  }

  /** Proveedor que devuelve lo grabado y marca la grabación vieja si cambió el prompt. */
  static final class Replay implements ModelInvocationPort {

    private final Recording recording;

    private boolean stale;

    Replay(Recording recordingParam) {
      this.recording = recordingParam;
    }

    @Override
    public ModelInvocationResult invoke(ResolvedModelInvocation invocation) {
      if (!sha256(providerPrompt(invocation)).equals(recording.promptSha256())) {
        stale = true;
        throw new IllegalStateException("La grabación se hizo con otro prompt");
      }
      return new ModelInvocationResult(recording.rawText(), "recorded", recording.model(), 0, 0);
    }

    @Override
    public String provider() {
      return "recorded";
    }

    @Override
    public String model() {
      return recording.model();
    }
  }

  private static FunctionModelConfigRepository configs() {
    FunctionModelConfigRepository configs = mock(FunctionModelConfigRepository.class);
    when(configs.find(any(ModelFunction.class), any()))
        .thenReturn(Optional.of(new FunctionModelConfigRepository.Config(DEPLOYMENT, true)));
    return configs;
  }

  private static ModelDeploymentRepository deployments(String model) {
    ModelDeploymentRepository deployments = mock(ModelDeploymentRepository.class);
    when(deployments.byId(any()))
        .thenReturn(Optional.of(new ModelDeploymentSummary(DEPLOYMENT, "corpus", model, "1", "enabled")));
    return deployments;
  }
}

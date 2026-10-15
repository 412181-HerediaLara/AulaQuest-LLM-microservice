package ar.edu.utn.frc.tup.piv.llm.provider.onnx;

import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.onnx.AbstractInProcessEmbeddingModel;
import dev.langchain4j.model.embedding.onnx.OnnxBertBiEncoder;
import dev.langchain4j.model.embedding.onnx.OnnxEmbeddingModel;
import dev.langchain4j.model.embedding.onnx.PoolingMode;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

/** {@link TextEmbedder} sobre ONNX Runtime vía langchain4j-embeddings. El
 * modelo se carga una sola vez, al construir el bean, para que un archivo
 * faltante haga fallar el arranque y no la primera pregunta de un alumno.
 *
 * <p>Con un tope de hilos, ONNX Runtime usa a lo sumo esa cantidad para cada
 * inferencia y los textos de un lote se procesan de a uno: así se limita solo
 * el cómputo de embeddings y no la CPU de todo el servicio. Sin tope (0), ONNX
 * Runtime usa todos los núcleos, como antes. */
final class OnnxTextEmbedder implements TextEmbedder {
  /** Modelo ONNX cargado en memoria, compartido entre invocaciones. */
  private final AbstractInProcessEmbeddingModel model;

  /** Opciones de la sesión acotada; viven tanto como la sesión. Nulas sin tope. */
  private final OrtSession.SessionOptions sessionOptions;

  /** @param modelPath archivo {@code .onnx} del modelo
   * @param tokenizerPath archivo {@code tokenizer.json} del mismo modelo
   * @throws IllegalStateException si alguno de los dos archivos no es legible */
  OnnxTextEmbedder(Path modelPath, Path tokenizerPath) {
    this(modelPath, tokenizerPath, 0);
  }

  /** @param modelPath archivo {@code .onnx} del modelo
   * @param tokenizerPath archivo {@code tokenizer.json} del mismo modelo
   * @param threads hilos máximos de ONNX Runtime por inferencia; 0 o menos, sin tope
   * @throws IllegalStateException si un archivo no es legible o el modelo no carga */
  OnnxTextEmbedder(Path modelPath, Path tokenizerPath, int threads) {
    Path modelFile = readable(modelPath, "model-path");
    Path tokenizerFile = readable(tokenizerPath, "tokenizer-path");
    if (threads <= 0) {
      this.sessionOptions = null;
      this.model = new OnnxEmbeddingModel(modelFile, tokenizerFile, PoolingMode.MEAN);
      return;
    }
    this.sessionOptions = boundedOptions(threads);
    this.model =
        new BoundedModel(encoder(modelFile, tokenizerFile, sessionOptions), singleThread());
  }

  /** {@inheritDoc} */
  @Override
  public Result embedAll(List<String> texts) {
    var response = model.embedAll(texts.stream().map(TextSegment::from).toList());
    var usage = response.tokenUsage();
    int tokens =
        usage == null || usage.inputTokenCount() == null ? 0 : usage.inputTokenCount();
    return new Result(response.content().stream().map(Embedding::vector).toList(), tokens);
  }

  /** @return {@code true} si la sesión tiene un tope de hilos */
  boolean bounded() {
    return sessionOptions != null;
  }

  private static OrtSession.SessionOptions boundedOptions(int threads) {
    try {
      OrtSession.SessionOptions options = new OrtSession.SessionOptions();
      options.setIntraOpNumThreads(threads);
      options.setInterOpNumThreads(1);
      return options;
    } catch (OrtException failure) {
      throw new IllegalStateException(
          "llm.provider.onnx-local.threads no se pudo aplicar: " + failure.getMessage(), failure);
    }
  }

  private static OnnxBertBiEncoder encoder(
      Path modelFile, Path tokenizerFile, OrtSession.SessionOptions options) {
    OrtEnvironment environment = OrtEnvironment.getEnvironment();
    try (InputStream tokenizerJson = Files.newInputStream(tokenizerFile)) {
      OrtSession session = environment.createSession(modelFile.toString(), options);
      return new OnnxBertBiEncoder(environment, session, tokenizerJson, PoolingMode.MEAN);
    } catch (OrtException | IOException failure) {
      throw new IllegalStateException(
          "No se pudo cargar el modelo ONNX local: " + failure.getMessage(), failure);
    }
  }

  /** @return un ejecutor de un solo hilo daemon: los textos de un lote van de a uno */
  private static Executor singleThread() {
    return Executors.newSingleThreadExecutor(
        runnable -> {
          Thread thread = new Thread(runnable, "onnx-embeddings");
          thread.setDaemon(true);
          return thread;
        });
  }

  private static Path readable(Path path, String property) {
    if (path == null || !Files.isReadable(path)) {
      throw new IllegalStateException(
          "llm.provider.onnx-local." + property + " no apunta a un archivo legible: " + path);
    }
    return path;
  }

  /** Modelo de langchain4j sobre una sesión creada con tope de hilos. */
  private static final class BoundedModel extends AbstractInProcessEmbeddingModel {
    /** Codificador sobre la sesión acotada. */
    private final OnnxBertBiEncoder encoder;

    /** @param encoderParam codificador sobre la sesión acotada
     * @param executor ejecutor de los textos de un lote */
    BoundedModel(OnnxBertBiEncoder encoderParam, Executor executor) {
      super(executor);
      this.encoder = encoderParam;
    }

    @Override
    protected OnnxBertBiEncoder model() {
      return encoder;
    }
  }
}

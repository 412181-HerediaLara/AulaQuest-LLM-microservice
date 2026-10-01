package ar.edu.utn.frc.tup.piv.llm.provider.onnx;

import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.onnx.OnnxEmbeddingModel;
import dev.langchain4j.model.embedding.onnx.PoolingMode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** {@link TextEmbedder} sobre ONNX Runtime vía langchain4j-embeddings. El
 * modelo se carga una sola vez, al construir el bean, para que un archivo
 * faltante haga fallar el arranque y no la primera pregunta de un alumno. */
final class OnnxTextEmbedder implements TextEmbedder {
  /** Modelo ONNX cargado en memoria, compartido entre invocaciones. */
  private final OnnxEmbeddingModel model;

  /** @param modelPath archivo {@code .onnx} del modelo
   * @param tokenizerPath archivo {@code tokenizer.json} del mismo modelo
   * @throws IllegalStateException si alguno de los dos archivos no es legible */
  OnnxTextEmbedder(Path modelPath, Path tokenizerPath) {
    this.model =
        new OnnxEmbeddingModel(
            readable(modelPath, "model-path"), readable(tokenizerPath, "tokenizer-path"),
            PoolingMode.MEAN);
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

  private static Path readable(Path path, String property) {
    if (path == null || !Files.isReadable(path)) {
      throw new IllegalStateException(
          "llm.provider.onnx-local." + property + " no apunta a un archivo legible: " + path);
    }
    return path;
  }
}

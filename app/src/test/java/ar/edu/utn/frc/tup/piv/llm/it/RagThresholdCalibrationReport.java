package ar.edu.utn.frc.tup.piv.llm.it;

import java.time.LocalDate;
import java.util.List;

/** #4005 — arma el markdown de la tabla de calibración del umbral de abstención. */
final class RagThresholdCalibrationReport {

  private RagThresholdCalibrationReport() { }

  static String markdown(
      RagBenchmarkCorpusFixture.Loaded corpus, List<RagThresholdCalibration> rows, LocalDate date) {
    StringBuilder md = new StringBuilder(4096);
    md.append("# Calibración del umbral de abstención del RAG (#4005)\n\n")
        .append("> Generado por `RagQualityCalibrationIT` el ").append(date)
        .append(". No editar a mano: se regenera con el comando de la clase.\n\n")
        .append("## Cómo se midió\n\n")
        .append("- **Corpus:** `rag-benchmark-corpus.json` de Lara (#4000), estado `")
        .append(corpus.status()).append("`: **sintético**, todavía no validado por la cátedra. ")
        .append(corpus.documents()).append(" documentos, ").append(corpus.chunks())
        .append(" fragmentos, ").append(corpus.cases().size()).append(" consultas (")
        .append(corpus.answerCases()).append(" con respuesta esperada y ")
        .append(corpus.abstentionCases()).append(" que deben abstenerse).\n")
        .append("- **Embeddings:** `multilingual-e5-base` (ONNX local int8, ADR-023), los mismos que")
        .append(" usaría producción. Con el proveedor `fake` la tabla no tendría sentido.\n")
        .append("- **Runner:** `RagBenchmarkService` de Lara (#4002) con `top_k = ")
        .append(RagQualityCalibrationIT.TOP_K).append("` y `min_chunks = ")
        .append(RagQualityCalibrationIT.MIN_CHUNKS)
        .append("` (los de V56); solo varía `min_score`.\n")
        .append("- **Respuestas sin respaldo:** consultas que debían abstenerse y se respondieron.\n")
        .append("- **Abstenciones de más:** consultas con respuesta esperada en las que se abstuvo.\n\n")
        .append("## Tabla\n\n")
        .append("| Umbral (`min_score`) | recall@3 | Respuestas sin respaldo | Abstenciones correctas |")
        .append(" Abstenciones de más |\n")
        .append("|---:|---:|---:|---:|---:|\n");
    var recommended = RagThresholdCalibration.recommend(rows);
    for (RagThresholdCalibration row : rows) {
      boolean chosen = recommended.map(r -> r.minScore() == row.minScore()).orElse(false);
      String mark = chosen ? " **←**" : "";
      md.append("| ").append(RagQualityCalibrationIT.score(row.minScore())).append(mark)
          .append(" | ").append(RagQualityCalibrationIT.percent(row.recallAt3()))
          .append(row.meetsRecall() ? "" : " ✗")
          .append(" | ").append(row.unsupportedAnswers()).append(" / ").append(row.abstentionCases())
          .append(" | ").append(row.correctAbstentions()).append(" / ").append(row.abstentionCases())
          .append(" | ").append(row.wrongAbstentions()).append(" / ").append(corpus.answerCases())
          .append(" |\n");
    }
    md.append("\n✗ = no cumple recall@3 ≥ 85 %.\n\n## Propuesta\n\n");
    if (recommended.isEmpty()) {
      md.append("Ningún umbral de la tabla mantiene recall@3 ≥ 85 %: no se propone un valor.\n");
    } else {
      RagThresholdCalibration best = recommended.get();
      md.append("Proponer **`min_score = ").append(RagQualityCalibrationIT.score(best.minScore()))
          .append("`** (hoy el default de V56 es `-1`, que nunca se abstiene).\n\n")
          .append("- Regla: entre los umbrales con recall@3 ≥ 85 %, el que más abstenciones correctas")
          .append(" logra; ante empate, el de mayor recall@3 y después el más bajo.\n")
          .append("- Con ese valor: recall@3 ").append(RagQualityCalibrationIT.percent(best.recallAt3()))
          .append(", ").append(best.correctAbstentions()).append(" de ").append(best.abstentionCases())
          .append(" abstenciones correctas, ").append(best.unsupportedAnswers())
          .append(" respuestas sin respaldo y ").append(best.wrongAbstentions())
          .append(" abstenciones de más.\n")
          .append("- **El default no se cambia en este PR:** requiere el OK del dueño de la HU y, por")
          .append(" ser un corpus sintético, conviene repetir la calibración con el corpus de la")
          .append(" cátedra antes de fijarlo.\n");
    }
    return md.toString();
  }
}

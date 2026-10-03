package ar.edu.utn.frc.tup.piv.llm.domain.rag;

/** Normaliza una transcripción cruda a texto plano, sin importar el formato en
 * que la entregue Cursos o el proveedor: soporta WebVTT (`.vtt`), SubRip
 * (`.srt`) y texto plano. Quita cabeceras, marcas de tiempo, índices de cue y
 * etiquetas de estilo. Pura y sin framework. */
public final class TranscriptTextNormalizer {

  private TranscriptTextNormalizer() { }

  /** @param raw transcripción cruda (VTT, SRT o texto)
   * @return el texto plano concatenado, sin marcas de tiempo ni etiquetas */
  public static String normalize(String raw) {
    if (raw == null || raw.isBlank()) {
      return "";
    }
    StringBuilder out = new StringBuilder();
    for (String line : raw.replace("\r\n", "\n").replace("\r", "\n").split("\n")) {
      String text = line.trim();
      if (text.isEmpty()
          || "WEBVTT".equalsIgnoreCase(text)
          || "NOTE".equalsIgnoreCase(text)
          || text.contains("-->")
          || text.matches("\\d+")) {
        continue;
      }
      text = text.replaceAll("<[^>]+>", "").replaceAll("\\{[^}]*\\}", "").trim();
      if (!text.isEmpty()) {
        out.append(text).append(' ');
      }
    }
    return out.toString().replaceAll("\\s+", " ").trim();
  }
}

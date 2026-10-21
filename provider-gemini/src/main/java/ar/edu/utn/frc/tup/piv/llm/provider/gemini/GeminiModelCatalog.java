package ar.edu.utn.frc.tup.piv.llm.provider.gemini;

import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Filtra el catálogo de Google a modelos que este adapter puede usar para
 * evaluación conversacional de texto. */
final class GeminiModelCatalog {
  /** Familias que pueden exponer {@code generateContent}, pero requieren un
   * contrato de imagen, audio, voz, investigación o agente distinto al chat. */
  private static final List<String> NON_TEXT_MARKERS = List.of(
      "image", "nano-banana", "tts", "transcribe", "lyria", "robotics",
      "computer-use", "antigravity", "deep-research", "omni");

  /** Modelos que ofrece el descubrimiento: los de chat que el relevamiento de
   * proveedores por dominio no marca como «No compatible». Gemini 2.5
   * Flash-Lite ya fue retirado y el resto del catálogo no está evaluado. */
  private static final Set<String> OFFERED_MODELS = Set.of("gemini-3.5-flash-lite");

  private GeminiModelCatalog() { }

  /** @param modelId identificador informado por Gemini
   * @return si el backend puede invocarlo con un prompt y consumir texto */
  static boolean isTextModel(String modelId) {
    String id = modelId == null ? "" : modelId.trim().toLowerCase(Locale.ROOT);
    return !id.isBlank() && NON_TEXT_MARKERS.stream().noneMatch(id::contains);
  }

  /** @param modelId id del modelo, con o sin el prefijo {@code models/}
   * @return {@code true} si el modelo está en la lista que ofrece el
   *     descubrimiento */
  static boolean isOffered(String modelId) {
    String id = modelId == null ? "" : modelId.trim().toLowerCase(Locale.ROOT);
    return OFFERED_MODELS.contains(id.replaceFirst("^models/", ""));
  }
}

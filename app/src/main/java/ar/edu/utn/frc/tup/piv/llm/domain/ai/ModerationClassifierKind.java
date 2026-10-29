package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;

/** Tipo de clasificador de la moderación social del chat. Cada uno habla un
 * protocolo distinto (el safeguard responde una categoría con la política del
 * prompt; omni, scores por categoría) y conserva el id de proveedor con el que
 * se calibraron sus umbrales, se llevan sus breakers y se guardan sus
 * grabaciones: elegir otro modelo del mismo tipo no los cambia. */
public enum ModerationClassifierKind {
  /** Safeguard de Groq ({@code openai/gpt-oss-safeguard-20b}): decide primero. */
  SAFEGUARD("llama-guard", "safeguard"),
  /** omni-moderation de OpenAI: el respaldo. */
  OPENAI_MODERATION("omni-moderation", "omni-moderation"),
  /** Jev de TypeSafe vía OpenRouter ({@code typesafe/jev-*}): decisión tipada. */
  JEV("jev", null),
  /** Servicio propio de toxicidad ({@code multilingual-toxicity-small}, ONNX): siete scores. */
  ONNX_TOXICITY("onnx-toxicity", "multilingual-toxicity");

  /** Id de proveedor de moderación. */
  private final String provider;
  /** Fragmento del id de modelo que reconoce el tipo; {@code null} para JEV. */
  private final String marker;

  ModerationClassifierKind(String providerIdParam, String markerParam) {
    this.provider = providerIdParam;
    this.marker = markerParam;
  }

  /** @return id de proveedor de moderación (severidad, breaker, grabaciones) */
  public String providerId() {
    return provider;
  }

  /** Devuelve el tipo de clasificador que sabe llamar al modelo indicado.
   * JEV se reconoce antes que los markers usando
   * {@link DecisionModels#isDecision}; un marker {@code null} no coincide.
   * @param modelId id del modelo publicado por el proveedor
   * @return el tipo de clasificador que lo sabe llamar, o vacío si ninguno */
  public static Optional<ModerationClassifierKind> of(String modelId) {
    if (DecisionModels.isDecision(modelId)) {
      return Optional.of(JEV);
    }
    String id = modelId == null ? "" : modelId.trim().toLowerCase(Locale.ROOT);
    return Arrays.stream(values())
        .filter(kind -> kind.marker != null && id.contains(kind.marker))
        .findFirst();
  }
}

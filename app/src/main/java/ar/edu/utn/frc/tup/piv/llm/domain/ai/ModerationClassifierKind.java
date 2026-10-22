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
  OPENAI_MODERATION("omni-moderation", "omni-moderation");

  /** Id de proveedor de moderación. */
  private final String provider;
  /** Fragmento del id de modelo que reconoce el tipo. */
  private final String marker;

  ModerationClassifierKind(String providerIdParam, String markerParam) {
    this.provider = providerIdParam;
    this.marker = markerParam;
  }

  /** @return id de proveedor de moderación (severidad, breaker, grabaciones) */
  public String providerId() {
    return provider;
  }

  /** @param modelId id del modelo tal como lo publica el proveedor
   * @return el tipo de clasificador que lo sabe llamar, o vacío si ninguno */
  public static Optional<ModerationClassifierKind> of(String modelId) {
    String id = modelId == null ? "" : modelId.trim().toLowerCase(Locale.ROOT);
    return Arrays.stream(values()).filter(kind -> id.contains(kind.marker)).findFirst();
  }
}

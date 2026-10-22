package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ModelNotRegistrableException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModerationClassifierKind;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Tipo de un modelo registrado: {@code chat}, {@code embedding} o
 * {@code moderation} (clasificador de la moderación social). */
final class ModelKinds {
  /** Tipo de los clasificadores de la moderación social. */
  private static final String MODERATION = "moderation";
  /** Tipos de modelo que se pueden registrar. */
  private static final Set<String> KINDS = Set.of("chat", "embedding", MODERATION);

  private ModelKinds() { }

  /** El pedido manda; sin pedido se infiere del nombre. Un clasificador solo
   * se registra como moderation, y un modelo que no lo es tampoco: el Round
   * Robin no lo sabría llamar y un clasificador no responde como chat.
   * @param modelId modelo del proveedor
   * @param kind tipo pedido, o {@code null}
   * @return el tipo del modelo */
  static String of(String modelId, String kind) {
    boolean classifier = ModerationClassifierKind.of(modelId).isPresent();
    if (kind != null && !kind.isBlank()) {
      String normalized = kind.trim().toLowerCase(Locale.ROOT);
      if (!KINDS.contains(normalized)) {
        throw CatalogCodes.unprocessable("kind debe ser chat, embedding o moderation", "kind",
            CatalogCodes.VALIDATION_INVALID_VALUE,
            Map.of("allowed", List.of("chat", "embedding", "moderation")));
      }
      if (MODERATION.equals(normalized) != classifier) {
        throw new ModelNotRegistrableException(classifier
            ? "El modelo " + modelId + " es un clasificador de moderación."
            : "El modelo " + modelId + " no es un clasificador de moderación.");
      }
      return normalized;
    }
    if (classifier) {
      return MODERATION;
    }
    return namedEmbedding(modelId) ? "embedding" : "chat";
  }

  /** @param modelId modelo del proveedor
   * @return {@code true} si el nombre dice que es de embeddings */
  static boolean namedEmbedding(String modelId) {
    return modelId.toLowerCase(Locale.ROOT).contains("embed");
  }
}

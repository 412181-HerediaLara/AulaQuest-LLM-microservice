package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ModelNotRegistrableException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.DecisionModels;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModerationClassifierKind;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Tipo de un modelo registrado: {@code chat}, {@code embedding},
 * {@code moderation} (clasificador de la moderación social) o {@code decision}. */
final class ModelKinds {
  /** Tipo de los clasificadores de la moderación social. */
  private static final String MODERATION = "moderation";
  /** Tipos de modelo que se pueden registrar. */
  private static final Set<String> KINDS = Set.of("chat", "embedding", MODERATION, DecisionModels.KIND);

  private ModelKinds() { }

  /** El pedido manda; sin pedido se infiere del nombre. Un clasificador solo
   * se registra como moderation, y un modelo de decisiones solo como decision.
   * @param modelId modelo del proveedor
   * @param kind tipo pedido, o {@code null}
   * @return el tipo del modelo */
  static String of(String modelId, String kind) {
    boolean decision = DecisionModels.isDecision(modelId);
    if (kind != null && !kind.isBlank()) {
      return validatedKind(modelId, kind, decision);
    }
    return inferredKind(modelId, decision);
  }

  private static String validatedKind(String modelId, String kind, boolean decision) {
    String normalized = kind.trim().toLowerCase(Locale.ROOT);
    if (!KINDS.contains(normalized)) {
      throw CatalogCodes.unprocessable("kind debe ser chat, embedding, moderation o decision", "kind",
          CatalogCodes.VALIDATION_INVALID_VALUE,
          Map.of("allowed", List.of("chat", "embedding", "moderation", DecisionModels.KIND)));
    }
    checkDecisionKind(modelId, normalized, decision);
    if (!decision) {
      checkModerationKind(modelId, normalized);
    }
    return normalized;
  }

  private static void checkDecisionKind(String modelId, String normalized, boolean decision) {
    if (DecisionModels.KIND.equals(normalized) != decision) {
      throw notRegistrable(modelId, decision, "un modelo de decisiones.");
    }
  }

  private static void checkModerationKind(String modelId, String normalized) {
    boolean classifier = ModerationClassifierKind.of(modelId).isPresent();
    if (MODERATION.equals(normalized) != classifier) {
      throw notRegistrable(modelId, classifier, "un clasificador de moderación.");
    }
  }

  private static ModelNotRegistrableException notRegistrable(
      String modelId, boolean affirmative, String target) {
    return new ModelNotRegistrableException(
        "El modelo " + modelId + (affirmative ? " es " : " no es ") + target);
  }

  private static String inferredKind(String modelId, boolean decision) {
    if (decision) {
      return DecisionModels.KIND;
    }
    if (ModerationClassifierKind.of(modelId).isPresent()) {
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

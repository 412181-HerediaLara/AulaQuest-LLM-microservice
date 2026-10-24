package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.Map;

/** Tipo de modelo que admite cada función, igual en la asignación global y
 * en la del curso: Embeddings solo modelos de embeddings y el resto un modelo
 * de chat; un clasificador de moderación solo sirve para la moderación
 * social, que valida sus clasificadores aparte. */
final class DeploymentKindRule {
  /** Tipo de los modelos de embeddings. */
  private static final String EMBEDDING = "embedding";
  /** Tipo de los clasificadores de moderación. */
  private static final String MODERATION = "moderation";

  private DeploymentKindRule() {
    // solo métodos estáticos
  }

  /** @param function función objetivo
   * @param kind tipo del modelo: chat, embedding o moderation
   * @throws CodedException {@code LLM_DEPLOYMENT_KIND_MISMATCH} si no sirve */
  static void check(ModelFunction function, String kind) {
    boolean embedding = EMBEDDING.equals(kind);
    if (function == ModelFunction.EMBEDDING && !embedding) {
      throw mismatch("Embeddings solo admite modelos de embeddings", function, EMBEDDING);
    }
    boolean classifier = MODERATION.equals(kind) && function != ModelFunction.SOCIAL_MODERATION;
    if (function != ModelFunction.EMBEDDING && (embedding || classifier)) {
      throw mismatch("Esta función necesita un modelo de chat", function, "chat");
    }
  }

  private static CodedException mismatch(String detail, ModelFunction function, String expectedKind) {
    return new CodedException(CatalogCodes.LLM_DEPLOYMENT_KIND_MISMATCH, detail,
        Map.of("function", function.name(), "expectedKind", expectedKind));
  }
}

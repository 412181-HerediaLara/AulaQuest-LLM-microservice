package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** The models an organization admits for practical grading. An empty list
 * admits any chat model; with a list, only the listed provider and model
 * pairs can grade (a teacher key activation outside it falls back to the
 * organization). */
public interface PracticalGraderAllowedModels {
  /** @param organizationId organization
   * @return its list, in a stable order; empty admits any chat model */
  List<Model> list(UUID organizationId);

  /** Replaces the whole list of an organization.
   * @param organizationId organization
   * @param models the models to leave, without duplicates
   * @param actor admin who changes the list
   * @param at instant of the change */
  void replace(UUID organizationId, List<Model> models, UUID actor, Instant at);

  /** @param organizationId organization
   * @param providerKey provider protocol of the model
   * @param modelId id of the model at the provider
   * @return whether that model may grade: always when the organization has
   *     no list, else only if listed */
  default boolean admits(UUID organizationId, String providerKey, String modelId) {
    var allowed = list(organizationId);
    var wanted = Model.of(providerKey, modelId);
    return allowed.isEmpty() || allowed.stream().anyMatch(model -> Model.of(model.providerKey(), model.modelId())
        .equals(wanted));
  }

  /** @param providerKey provider protocol
   * @param modelId id of the model at the provider */
  record Model(String providerKey, String modelId) {
    /** @param providerKey provider protocol
     * @param modelId model id
     * @return the model with both parts trimmed and in lower case, the way
     *     two models are compared */
    public static Model of(String providerKey, String modelId) {
      return new Model(normalize(providerKey), normalize(modelId));
    }

    private static String normalize(String value) {
      return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }
  }
}

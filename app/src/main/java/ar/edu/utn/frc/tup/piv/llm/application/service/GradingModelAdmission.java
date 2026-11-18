package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PersonalKeyActivationPort.Activation;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyUse;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PracticalGraderAllowedModels;
import java.util.Map;
import java.util.UUID;

/** Whether the organization of a course admits a model for practical grading.
 * Without a list of admitted models any chat model goes. */
final class GradingModelAdmission {
  /** Reason of the error of a model outside the list admitted for grading. */
  private static final String REASON_MODEL_NOT_ALLOWED = "model_not_allowed_for_grading";

  /** Organization of the courses. */
  private final PersonalKeyOrganization organizations;

  /** Models the organization admits for practical grading, or {@code null}. */
  private PracticalGraderAllowedModels graderModels;

  /** @param organizationsParam organization of the courses */
  GradingModelAdmission(PersonalKeyOrganization organizationsParam) {
    this.organizations = organizationsParam;
  }

  /** @param graderModelsParam models the organization admits for practical grading */
  void use(PracticalGraderAllowedModels graderModelsParam) {
    this.graderModels = graderModelsParam;
  }

  /** @param course course of the activation
   * @param candidate model chosen for it
   * @throws CodedException if the organization does not admit the model */
  void require(UUID course, CourseModelAssignmentPort.Candidate candidate) {
    if (!admits(course, candidate.providerKey(), candidate.modelId())) {
      throw new CodedException(CatalogCodes.LLM_MODEL_NOT_ALLOWED_FOR_GRADING,
          "Este modelo no está habilitado para corregir prácticos en tu organización",
          Map.of("reason", REASON_MODEL_NOT_ALLOWED, "deploymentId", candidate.id()));
    }
  }

  /** @param course course of the model
   * @param providerKey provider of the model
   * @param modelId id of the model at the provider
   * @return whether the organization admits it */
  boolean admits(UUID course, String providerKey, String modelId) {
    return graderModels == null || organizations.organizationOfCourse(course)
        .map(organization -> graderModels.admits(organization, providerKey, modelId)).orElse(true);
  }

  // Only the practical grader has a list of admitted models; null elsewhere.
  Boolean allowedFor(Activation activation, boolean mine) {
    if (!mine || activation.use() != PersonalKeyUse.PRACTICAL_GRADER) {
      return null;
    }
    var deployment = activation.model().deployment();
    return admits(activation.course(), deployment.provider(), deployment.modelId());
  }
}

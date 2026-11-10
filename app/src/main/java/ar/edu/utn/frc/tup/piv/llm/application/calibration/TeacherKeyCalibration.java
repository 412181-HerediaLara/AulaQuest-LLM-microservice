package ar.edu.utn.frc.tup.piv.llm.application.calibration;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationRunFundingPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderAvailabilityPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.PersonalKeyActivationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.PersonalKeyOrganization;
import ar.edu.utn.frc.tup.piv.llm.application.service.PersonalKeyTerms;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.DecisionModels;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyUse;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Calibración del curso pagada por el docente (fase 4c, decisión 11): valida
 * que la key sea suya y de la organización del curso, y al activar la corrida
 * aprobada deja ese modelo como evaluador del curso con la activación
 * EVALUATOR de su key. */
@Service
public class TeacherKeyCalibration {
  /** Valor de {@code funding} que paga la key del docente. */
  public static final String FUNDING = "TEACHER_KEY";
  /** Función del curso que se asigna, en minúscula. */
  private static final String EVALUATOR = "evaluator";
  /** Param con el modelo que originó la falla. */
  private static final String DEPLOYMENT_ID = "deploymentId";
  /** Estado de una asignación ya calibrada. */
  private static final String ACTIVE = "ACTIVE";

  /** Modelos con su key, para validar el que se elige. */
  private final CourseModelAssignmentPort models;
  /** Protocolos instalados. */
  private final ProviderAvailabilityPort providers;
  /** Una key personal solo calibra cursos de su organización. */
  private final PersonalKeyOrganization organizations;
  /** Términos de uso de datos que se aceptan al lanzar. */
  private final PersonalKeyTerms terms;
  /** Quién paga cada corrida. */
  private final CalibrationRunFundingPort funding;
  /** Activación de la key del docente (L9, sin cambios). */
  private final PersonalKeyActivationService activations;

  /** @param modelsParam modelos con su key
   * @param providersParam protocolos instalados
   * @param organizationsParam organización de las keys y de los cursos
   * @param termsParam términos vigentes
   * @param fundingParam quién paga cada corrida
   * @param activationsParam activación de la key del docente */
  public TeacherKeyCalibration(CourseModelAssignmentPort modelsParam, ProviderAvailabilityPort providersParam,
      PersonalKeyOrganization organizationsParam, PersonalKeyTerms termsParam,
      CalibrationRunFundingPort fundingParam,
      PersonalKeyActivationService activationsParam) {
    this.models = modelsParam;
    this.providers = providersParam;
    this.organizations = organizationsParam;
    this.terms = termsParam;
    this.funding = fundingParam;
    this.activations = activationsParam;
  }

  /** Valida el pedido de calibrar con la key del docente.
   * @param course curso
   * @param deploymentId modelo de una de las keys del docente
   * @param actor docente que lanza la corrida
   * @param termsVersion versión de los términos que acepta */
  public void admit(UUID course, UUID deploymentId, UUID actor, String termsVersion) {
    if (deploymentId == null) {
      throw CatalogCodes.unprocessable("Falta el modelo de tu key para calibrar", "personal_deployment_id",
          CatalogCodes.VALIDATION_REQUIRED, Map.of());
    }
    if (actor == null) {
      throw new CodedException(CatalogCodes.LLM_DEPLOYMENT_FOREIGN_SCOPE,
          "La calibración con key personal la lanza una persona docente", Map.of(DEPLOYMENT_ID, deploymentId));
    }
    if (!terms.isCurrent(termsVersion)) {
      throw new CodedException(CatalogCodes.LLM_PERSONAL_KEY_TERMS_REQUIRED,
          "Aceptá los términos de uso de datos vigentes para calibrar con tu key",
          Map.of("requiredVersion", terms.current().version()));
    }
    var candidate = models.candidates(List.of(deploymentId)).stream().findFirst()
        .orElseThrow(() -> new CodedException(CatalogCodes.LLM_DEPLOYMENT_NOT_FOUND, "El modelo no existe",
            Map.of(DEPLOYMENT_ID, deploymentId)));
    if (!actor.equals(candidate.ownerUserId())) {
      throw new CodedException(CatalogCodes.LLM_DEPLOYMENT_FOREIGN_SCOPE,
          "Elegí un modelo de una de tus keys personales", Map.of(DEPLOYMENT_ID, deploymentId));
    }
    if (!organizations.credentialInCourseOrganization(candidate.credentialId(), course)) {
      throw new CodedException(CatalogCodes.LLM_DEPLOYMENT_FOREIGN_SCOPE,
          "Tu key no pertenece a la organización de este curso", Map.of(DEPLOYMENT_ID, deploymentId));
    }
    if (!candidate.usable() || !providers.isInstalled(candidate.providerKey())) {
      throw new CodedException(CatalogCodes.LLM_DEPLOYMENT_DISABLED, "El modelo no está habilitado",
          Map.of(DEPLOYMENT_ID, deploymentId));
    }
    if (!"chat".equals(candidate.kind()) || DecisionModels.isDecision(candidate.modelId())) {
      throw new CodedException(CatalogCodes.LLM_DEPLOYMENT_KIND_MISMATCH,
          "El evaluador necesita un modelo de chat", Map.of("expectedKind", "chat"));
    }
  }

  /** Deja las corridas como pagadas por la key del docente.
   * @param runIds corridas recién creadas
   * @param owner docente dueño de la key
   * @param termsVersion términos que aceptó */
  public void mark(List<UUID> runIds, UUID owner, String termsVersion) {
    runIds.forEach(runId -> funding.markTeacherFunded(runId, owner, termsVersion));
  }

  /** Si la corrida la pagó el docente, su modelo queda como evaluador del
   * curso y su activación EVALUATOR nace en el mismo paso (primero la
   * asignación, porque la activación exige el modelo calibrado).
   * @param course curso
   * @param runId corrida recién activada
   * @return si era una corrida pagada por el docente */
  public boolean promoteIfTeacherFunded(UUID course, UUID runId) {
    var paid = funding.teacherFunding(runId);
    if (paid.isEmpty()) {
      return false;
    }
    var deployment = Optional.of(paid.get().deploymentId());
    var backups = models.find(course, EVALUATOR).map(CourseModelAssignmentPort.Assignment::backups)
        .orElse(List.of());
    models.replace(course, EVALUATOR, new CourseModelAssignmentPort.Assignment(deployment.get(),
        backups.stream().filter(backup -> !backup.equals(deployment.get())).toList(), ACTIVE), paid.get().owner());
    activations.activate(course, PersonalKeyUse.EVALUATOR, deployment.get(), paid.get().owner(),
        PersonalKeyActivationService.Options.accepting(paid.get().termsVersion()));
    return true;
  }
}

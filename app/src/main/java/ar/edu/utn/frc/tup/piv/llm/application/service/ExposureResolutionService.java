package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ExposureResolutionPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.InvalidConsumptionParameterException;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.ReasonText;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Cierra una retención PROVIDER_COST EXPOSED sin usage como pérdida
 * institucional. Valida la entrada, exige un humano y su organización; las
 * reglas económicas y la auditoría se aplican atómicamente en el ledger. */
@Service
public final class ExposureResolutionService {
  /** Página máxima de la lista de exposiciones. */
  public static final int MAX_PAGE = 200;
  /** Largo máximo de la referencia de evidencia, el de la columna. */
  private static final int MAX_EVIDENCE_LENGTH = 200;
  /** Campo público de la referencia. */
  private static final String EVIDENCE_FIELD = "evidence_reference";
  /** Campo público de la generación. */
  private static final String GENERATION_FIELD = "expected_generation";
  /** Ledger canónico. */
  private final ExposureResolutionPort ledger;
  /** Organización afirmada por el Gateway para el llamador. */
  private final OrganizationScopeContext organizations;

  /** @param ledgerParam ledger canónico, que también audita la decisión
   * @param organizationsParam organización del llamador */
  public ExposureResolutionService(ExposureResolutionPort ledgerParam, OrganizationScopeContext organizationsParam) {
    ledger = Objects.requireNonNull(ledgerParam, "ledgerParam");
    organizations = Objects.requireNonNull(organizationsParam, "organizationsParam");
  }

  /** Sin organización afirmada no se prueba la pertenencia: no existe.
   * @param input operación, generación, motivo, evidencia y clave
   * @param actor administrador humano autenticado
   * @return resolución persistida; la original en replay */
  public ExposureResolutionPort.Resolution resolve(Input input, CallerIdentity actor) {
    requireHuman(actor);
    if (input.expectedGeneration() == null || input.expectedGeneration() <= 0) {
      throw new InvalidConsumptionParameterException(GENERATION_FIELD, "expected_generation debe ser un entero positivo");
    }
    String reason = ReasonText.required(input.reason());
    String evidence = evidence(input.evidenceReference());
    UUID organization = organizations.organizationId()
        .orElseThrow(() -> new EconomicFailure(EconomicFailure.Reason.MISSING_CONFIGURATION));
    return ledger.resolveExposure(new ExposureResolutionPort.Command(organization, input.courseCohortId(),
        input.operationId(), input.expectedGeneration(),
        new ExposureResolutionPort.Decision(reason, evidence, input.idempotencyKey()),
        new ExposureResolutionPort.Actor(actor.delegatedUserId(), actor.requestId(), actor.traceparent())));
  }

  /** Lo que la resolución puede cerrar; otra organización ve una lista vacía.
   * @param courseCohortId cohorte de la ruta
   * @param limit tamaño de página, entre 1 y {@value #MAX_PAGE}
   * @param actor administrador humano autenticado
   * @return total pendiente y la página, las más antiguas primero */
  public ExposureResolutionPort.Exposures pendingExposures(UUID courseCohortId, int limit, CallerIdentity actor) {
    requireHuman(actor);
    if (limit < 1 || limit > MAX_PAGE) {
      throw new InvalidConsumptionParameterException("limit", "limit debe estar entre 1 y " + MAX_PAGE);
    }
    UUID organization = organizations.organizationId()
        .orElseThrow(() -> new EconomicFailure(EconomicFailure.Reason.MISSING_CONFIGURATION));
    return ledger.pendingExposures(new ExposureResolutionPort.Query(organization,
        Objects.requireNonNull(courseCohortId, "courseCohortId"), limit));
  }

  private static void requireHuman(CallerIdentity actor) {
    if (actor == null || !actor.user() || actor.delegatedUserId() == null) {
      throw new InvalidConsumptionParameterException("actor", "La resolución exige un administrador humano identificado");
    }
  }

  private static String evidence(String raw) {
    if (raw == null || raw.isBlank()) {
      throw new InvalidConsumptionParameterException(EVIDENCE_FIELD, "evidence_reference es obligatorio");
    }
    String trimmed = raw.trim();
    if (trimmed.length() > MAX_EVIDENCE_LENGTH || trimmed.chars().anyMatch(Character::isISOControl)) {
      throw new InvalidConsumptionParameterException(EVIDENCE_FIELD,
          "evidence_reference admite hasta " + MAX_EVIDENCE_LENGTH + " caracteres sin controles");
    }
    return trimmed;
  }

  /** @param courseCohortId cohorte de la ruta
   * @param operationId operación expuesta
   * @param expectedGeneration generación observada
   * @param reason motivo
   * @param evidenceReference referencia externa
   * @param idempotencyKey clave del comando */
  public record Input(UUID courseCohortId, UUID operationId, Long expectedGeneration, String reason,
      String evidenceReference, UUID idempotencyKey) {
    /** Exige identidades de ruta y clave. */
    public Input {
      Objects.requireNonNull(courseCohortId, "courseCohortId");
      Objects.requireNonNull(operationId, "operationId");
      Objects.requireNonNull(idempotencyKey, "idempotencyKey");
    }
  }
}

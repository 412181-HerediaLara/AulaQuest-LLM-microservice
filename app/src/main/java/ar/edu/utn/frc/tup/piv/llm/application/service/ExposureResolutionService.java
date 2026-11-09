package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AuditLoggingPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ExposureResolutionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.InvalidConsumptionParameterException;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.ReasonText;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Caso de uso administrativo: cerrar una retención PROVIDER_COST EXPOSED sin usage como pérdida
 * asumida por la institución. Valida la entrada, exige un humano identificado y audita la decisión;
 * las reglas económicas (estado, generación, request cerrada, intentos terminales, ausencia de
 * usage, unicidad) se aplican atómicamente en el ledger. */
@Service
public final class ExposureResolutionService {
  /** Acción de auditoría de la decisión. */
  static final String AUDIT_ACTION = "economy.exposure.institutional-loss";
  /** Largo máximo de la referencia de evidencia, el de la columna. */
  private static final int MAX_EVIDENCE_LENGTH = 200;
  /** Campo público de la referencia. */
  private static final String EVIDENCE_FIELD = "evidence_reference";
  /** Campo público de la generación. */
  private static final String GENERATION_FIELD = "expected_generation";
  /** Ledger canónico. */
  private final ExposureResolutionPort ledger;
  /** Auditoría obligatoria. */
  private final AuditLoggingPort audit;

  /** @param ledgerParam ledger canónico
   * @param auditParam auditoría */
  public ExposureResolutionService(ExposureResolutionPort ledgerParam, AuditLoggingPort auditParam) {
    ledger = Objects.requireNonNull(ledgerParam, "ledgerParam");
    audit = Objects.requireNonNull(auditParam, "auditParam");
  }

  /** @param input operación, generación, motivo, evidencia y clave
   * @param actor administrador humano autenticado
   * @return resolución persistida; la original en replay */
  public ExposureResolutionPort.Resolution resolve(Input input, CallerIdentity actor) {
    if (actor == null || !actor.user() || actor.delegatedUserId() == null) {
      throw new InvalidConsumptionParameterException("actor", "La resolución exige un administrador humano identificado");
    }
    if (input.expectedGeneration() == null || input.expectedGeneration() < 1) {
      throw new InvalidConsumptionParameterException(GENERATION_FIELD, "expected_generation debe ser un entero positivo");
    }
    String reason = ReasonText.required(input.reason());
    String evidence = evidence(input.evidenceReference());
    var resolution = ledger.resolveExposure(new ExposureResolutionPort.Command(input.courseCohortId(),
        input.operationId(), input.expectedGeneration(), reason, evidence, input.idempotencyKey(),
        actor.delegatedUserId(), actor.requestId(), actor.traceparent()));
    try {
      audit.record(AUDIT_ACTION, "gateway-economic-operation", resolution.operationId(), actor,
          "{\"course_cohort_id\":\"" + input.courseCohortId() + "\",\"resolution_id\":\"" + resolution.id()
              + "\",\"decision\":\"" + resolution.decision() + "\",\"released_usd\":\""
              + resolution.releasedUsd().toPlainString() + "\",\"replay\":" + resolution.replay() + "}");
    } catch (RuntimeException unavailable) {
      throw new EconomicFailure(EconomicFailure.Reason.PERSISTENCE_UNAVAILABLE, unavailable);
    }
    return resolution;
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

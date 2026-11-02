package ar.edu.utn.frc.tup.piv.llm.application.service.platform;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InstitutionalAdoptionPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InstitutionalCalibrationPort;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** La calibración institucional que el admin ofrece a todos los cursos: cada
 * curso la acepta o la rechaza; sin decisión queda pendiente. */
@Service
public class InstitutionalOfferService {
  /** Perfil institucional vigente. */
  private final InstitutionalCalibrationPort calibration;
  /** Decisiones de los cursos. */
  private final InstitutionalAdoptionPort adoptions;

  /** @param calibrationParam perfil institucional
   * @param adoptionsParam decisiones de los cursos */
  public InstitutionalOfferService(InstitutionalCalibrationPort calibrationParam,
      InstitutionalAdoptionPort adoptionsParam) {
    this.calibration = calibrationParam;
    this.adoptions = adoptionsParam;
  }

  /** @param courseId curso
   * @return la plantilla vigente y lo que decidió el curso; vacía sin perfil */
  @Transactional(readOnly = true)
  public Offer offer(UUID courseId) {
    Optional<UUID> rubric = calibration.profileRubric();
    if (rubric.isEmpty()) {
      return new Offer(null, Status.NONE, null);
    }
    var decision = adoptions.find(courseId, rubric.get());
    if (decision.isEmpty()) {
      return new Offer(rubric.get(), Status.PENDING, null);
    }
    var made = decision.get();
    return new Offer(rubric.get(), made.accepted() ? Status.ACCEPTED : Status.REJECTED, made.decidedAt());
  }

  /** @param courseId curso
   * @param rubricVersionId plantilla sobre la que decide; debe ser la vigente
   * @param accepted si la acepta
   * @param actor docente del curso
   * @return la oferta con la decisión guardada */
  @Transactional
  public Offer decide(UUID courseId, UUID rubricVersionId, boolean accepted, CallerIdentity actor) {
    UUID current = calibration.lockProfileRubric().orElse(null);
    if (current == null || !current.equals(rubricVersionId)) {
      throw new CodedException(CatalogCodes.LLM_INSTITUTIONAL_OFFER_STALE,
          "La calibración institucional cambió; recargá antes de decidir",
          current == null ? Map.of() : Map.<String, Object>of("rubric_version_id", current));
    }
    adoptions.save(courseId, new InstitutionalAdoptionPort.Decision(rubricVersionId, accepted,
        actor.delegatedUserId(), Instant.now()));
    return offer(courseId);
  }

  /** Estado de la oferta para el curso. */
  public enum Status {
    /** No hay perfil institucional. */
    NONE,
    /** El curso no decidió. */
    PENDING,
    /** El curso la aceptó. */
    ACCEPTED,
    /** El curso la rechazó. */
    REJECTED
  }

  /** Oferta vigente vista por un curso.
   * @param rubricVersionId plantilla vigente, o {@code null}
   * @param status estado para el curso
   * @param decidedAt cuándo decidió, o {@code null} */
  public record Offer(UUID rubricVersionId, Status status, Instant decidedAt) { }
}

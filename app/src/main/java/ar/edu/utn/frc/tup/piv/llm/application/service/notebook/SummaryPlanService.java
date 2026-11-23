package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SummaryPlanPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.InputGuard;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.UntrustedTextScreen;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.SummaryPlan;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.springframework.stereotype.Service;

/** Planes de los resúmenes del cuaderno (SDD 22, F13): el profesor los propone
 * en cada versión del resumen y el alumno retoca a mano el del último. Sus
 * textos son datos, nunca instrucciones: los que vienen del modelo se filtran y
 * los que manda el alumno se rechazan si intentan cambiar las reglas, con el
 * mismo criterio que el perfil del profesor. */
@Service
public class SummaryPlanService {
  /** Planes guardados. */
  private final SummaryPlanPort store;
  /** Delimitadores falsos, base64 legible y evasión. */
  private final UntrustedTextScreen screen = new UntrustedTextScreen();
  /** Intentos de sacarle el rol al profesor. */
  private final InputGuard inputGuard = new InputGuard();

  /** @param plansParam planes guardados */
  public SummaryPlanService(SummaryPlanPort plansParam) {
    this.store = plansParam;
  }

  /** Guarda el plan de un resumen nuevo, sin los textos sospechosos.
   * @param courseCohortId cohorte
   * @param learnerId alumno
   * @param messageId resumen recién guardado
   * @param plan plan que propuso el modelo
   * @return si quedó un plan para guardar */
  public boolean saveProposed(UUID courseCohortId, UUID learnerId, UUID messageId, SummaryPlan plan) {
    Optional<SummaryPlan> clean = sanitize(plan);
    clean.ifPresent(value -> store.save(courseCohortId, learnerId, messageId, value));
    return clean.isPresent();
  }

  /** @param courseCohortId cohorte
   * @param learnerId alumno
   * @param messageId resumen
   * @return el plan guardado de ese resumen, si lo hay */
  public Optional<SummaryPlanPort.Stored> find(UUID courseCohortId, UUID learnerId, UUID messageId) {
    return store.find(courseCohortId, learnerId, messageId);
  }

  /** @param courseCohortId cohorte
   * @param learnerId alumno
   * @param messageIds mensajes del historial
   * @return los planes que hay, por mensaje */
  public Map<UUID, SummaryPlanPort.Stored> plans(UUID courseCohortId, UUID learnerId, Collection<UUID> messageIds) {
    return store.findAll(courseCohortId, learnerId, messageIds);
  }

  /** @param courseCohortId cohorte
   * @param student alumno autenticado
   * @param messageId resumen
   * @return el plan; 404 si el mensaje no es un resumen del alumno o no tiene plan */
  public SummaryPlanPort.Stored get(UUID courseCohortId, CallerIdentity student, UUID messageId) {
    UUID learner = student.delegatedUserId();
    requireSummary(courseCohortId, learner, messageId);
    return store.find(courseCohortId, learner, messageId).orElseThrow(SummaryPlanService::notFound);
  }

  /** @param courseCohortId cohorte
   * @param student alumno autenticado
   * @param messageId resumen
   * @return dónde está el resumen; 404 si no es un resumen del alumno */
  public SummaryPlanPort.SummaryRef requireSummary(UUID courseCohortId, CallerIdentity student, UUID messageId) {
    return requireSummary(courseCohortId, student.delegatedUserId(), messageId);
  }

  // Retoque a mano: reordenar, renombrar o quitar secciones, sin modelo y
  // sin gastar.
  /** @param courseCohortId cohorte
   * @param student alumno autenticado
   * @param messageId resumen, el último de su conversación
   * @param plan plan nuevo
   * @param version versión que leyó el alumno
   * @return el plan guardado */
  public SummaryPlanPort.Stored update(UUID courseCohortId, CallerIdentity student, UUID messageId,
      SummaryPlan plan, int version) {
    UUID learner = student.delegatedUserId();
    SummaryPlanPort.SummaryRef ref = requireSummary(courseCohortId, learner, messageId);
    if (!ref.latest()) {
      throw new CodedException(CatalogCodes.LLM_NOTEBOOK_PLAN_NOT_LATEST,
          "Solo se puede retocar el plan del último resumen de la conversación");
    }
    if (suspicious(plan)) {
      throw new CodedException(CatalogCodes.LLM_AGENT_GUARDRAIL_BLOCKED,
          "El plan tiene texto que no se puede usar. Escribilo de otra forma.");
    }
    SummaryPlanPort.Stored current = store.find(courseCohortId, learner, messageId)
        .orElseThrow(SummaryPlanService::notFound);
    // Lo que marca el servidor (sin material) se conserva por sección.
    SummaryPlan stable = keepServerMarks(plan.withStableIds(Optional.of(current.plan())), current.plan());
    return store.update(courseCohortId, learner, messageId, stable, version)
        .orElseThrow(() -> new CodedException(CatalogCodes.LLM_NOTEBOOK_PLAN_VERSION_CONFLICT,
            "El plan cambió mientras lo editabas. Volvé a cargarlo."));
  }

  /** @param courseCohortId cohorte que se archiva
   * @return cuántos planes se borraron */
  public int deleteCohort(UUID courseCohortId) {
    return store.deleteByCohort(courseCohortId);
  }

  // Un texto sospechoso del modelo se descarta; si era el título o todas las
  // secciones, no queda plan.
  /** @param plan plan propuesto
   * @return el plan sin textos sospechosos, o vacío si no queda uno válido */
  Optional<SummaryPlan> sanitize(SummaryPlan plan) {
    if (unsafe(plan.title())) {
      return Optional.empty();
    }
    List<SummaryPlan.Section> sections = new ArrayList<>();
    for (SummaryPlan.Section section : plan.sections()) {
      if (!unsafe(section.title())) {
        sections.add(unsafe(section.focus()) ? new SummaryPlan.Section(section.id(), section.title(), "",
            section.depth(), section.examples(), section.uncovered()) : section);
      }
    }
    if (sections.isEmpty()) {
      return Optional.empty();
    }
    return Optional.of(new SummaryPlan(plan.title(), unsafe(plan.goal()) ? "" : plan.goal(), plan.level(),
        sections, plan.emphasis().stream().filter(item -> !unsafe(item)).toList(),
        plan.exclude().stream().filter(item -> !unsafe(item)).toList()));
  }

  private boolean suspicious(SummaryPlan plan) {
    return Stream.of(Stream.of(plan.title(), plan.goal()),
            plan.sections().stream().flatMap(section -> Stream.of(section.title(), section.focus())),
            plan.emphasis().stream(), plan.exclude().stream())
        .flatMap(stream -> stream).anyMatch(this::unsafe);
  }

  private boolean unsafe(String text) {
    return text != null && !text.isBlank() && (screen.rejectionReason(text).isPresent()
        || screen.hasInstructionEvasion(text) || inputGuard.isJailbreak(text));
  }

  private static SummaryPlan keepServerMarks(SummaryPlan plan, SummaryPlan current) {
    List<SummaryPlan.Section> sections = plan.sections().stream()
        .map(section -> section.withUncovered(current.sections().stream()
            .anyMatch(old -> old.uncovered() && java.util.Objects.equals(old.id(), section.id())
                && section.id() != null)))
        .toList();
    return new SummaryPlan(plan.title(), plan.goal(), plan.level(), sections, plan.emphasis(), plan.exclude());
  }

  private SummaryPlanPort.SummaryRef requireSummary(UUID courseCohortId, UUID learner, UUID messageId) {
    return store.summary(courseCohortId, learner, messageId).orElseThrow(SummaryPlanService::notFound);
  }

  private static CodedException notFound() {
    return new CodedException(CatalogCodes.LLM_NOTEBOOK_SOURCE_NOT_FOUND, "No encontramos ese resumen");
  }
}

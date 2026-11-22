package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.SummaryPlanPort;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.SummaryPlan;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/** El plan de un resumen del cuaderno en el contrato (SDD 22, F13).
 * @param messageId resumen al que pertenece
 * @param title título del resumen
 * @param goal para qué lo quiere el alumno
 * @param level basic, intermediate o advanced
 * @param sections secciones, en el orden del PDF
 * @param emphasis en qué enfocarse
 * @param exclude qué dejar afuera
 * @param version versión, para retocarlo sin pisar otro cambio
 * @param updatedAt cuándo cambió por última vez */
public record SummaryPlanView(@JsonProperty("message_id") UUID messageId, String title, String goal, String level,
    List<SectionView> sections, List<String> emphasis, List<String> exclude, int version,
    @JsonProperty("updated_at") OffsetDateTime updatedAt) {

  /** @param id identificador estable entre versiones
   * @param title título de la sección
   * @param focus qué explica
   * @param depth brief, normal o deep
   * @param examples si lleva ejemplos
   * @param uncovered si las fuentes no traen material sobre ella */
  public record SectionView(String id, String title, String focus, String depth, boolean examples,
      boolean uncovered) { }

  /** @param stored plan guardado
   * @return la vista del contrato */
  public static SummaryPlanView of(SummaryPlanPort.Stored stored) {
    SummaryPlan plan = stored.plan();
    return new SummaryPlanView(stored.messageId(), plan.title(), plan.goal(), plan.level().wire(),
        plan.sections().stream().map(section -> new SectionView(section.id(), section.title(), section.focus(),
            section.depth().wire(), section.examples(), section.uncovered())).toList(),
        plan.emphasis(), plan.exclude(), stored.version(), stored.updatedAt());
  }
}

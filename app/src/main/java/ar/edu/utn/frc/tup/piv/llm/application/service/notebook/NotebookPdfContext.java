package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InteractionUsagePort.Lane;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InteractionUsagePort.Slot;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookPdfJobPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentChatAllowance;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentChatSources;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Lo que el pedido de un PDF toma del resto del cuaderno (SDD 22): con qué key
 * se genera, qué fuentes eligió la conversación, el cobro de las interacciones
 * y las etiquetas de la fuente. */
@Component
public class NotebookPdfContext {
  /** Fuentes elegidas por conversación. */
  private final NotebookSelectionService selections;
  /** Material disponible del alumno. */
  private final AgentChatSources materials;
  /** Key del alumno y fuentes propias listas. */
  private final NotebookRuntime runtime;
  /** Interacciones del alumno. */
  private final AgentChatAllowance allowance;
  /** Etiquetas del alumno. */
  private final NotebookLabelService labels;
  /** Configuración técnica del PDF. */
  private final NotebookPdfProperties pdfProperties;

  /** @param selectionsParam fuentes elegidas por conversación
   * @param materialsParam material disponible del alumno
   * @param runtimeParam key del alumno y fuentes propias listas
   * @param allowanceParam interacciones del alumno
   * @param labelsParam etiquetas del alumno
   * @param propertiesParam configuración técnica del PDF */
  public NotebookPdfContext(NotebookSelectionService selectionsParam, AgentChatSources materialsParam,
      NotebookRuntime runtimeParam, AgentChatAllowance allowanceParam, NotebookLabelService labelsParam,
      NotebookPdfProperties propertiesParam) {
    this.selections = selectionsParam;
    this.materials = materialsParam;
    this.runtime = runtimeParam;
    this.allowance = allowanceParam;
    this.labels = labelsParam;
    this.pdfProperties = propertiesParam;
  }

  /** @return configuración técnica del PDF */
  public NotebookPdfProperties properties() {
    return pdfProperties;
  }

  /** @param courseCohortId curso
   * @param student alumno autenticado
   * @return con qué key se genera: la del alumno si responde con ella */
  public Lane lane(UUID courseCohortId, CallerIdentity student) {
    return runtime.studentKey(courseCohortId, student) == null ? Lane.COURSE : Lane.STUDENT_KEY;
  }

  /** @param courseCohortId curso
   * @param student alumno autenticado
   * @param conversationId conversación del resumen
   * @return las fuentes que eligió esa conversación; 422 si no queda ninguna */
  public NotebookPdfJobPort.Selection selection(UUID courseCohortId, CallerIdentity student, UUID conversationId) {
    var stored = selections.get(courseCohortId, student, conversationId);
    try {
      var chosen = NotebookSelection.choose(materials, new NotebookSelection.Request(courseCohortId, student,
          runtime.readySourceIds(courseCohortId, student), stored.documentIds(), stored.ownSourceIds()));
      return new NotebookPdfJobPort.Selection(chosen.selection().documents(), chosen.ownSources());
    } catch (CodedException none) {
      if (!CatalogCodes.LLM_AGENT_CHAT_NO_SOURCES.equals(none.code())) {
        throw none;
      }
      throw new CodedException(CatalogCodes.LLM_NOTEBOOK_PLAN_EMPTY,
          "Elegí al menos una fuente en la conversación para armar el PDF", none);
    }
  }

  // Se cobran una por una; si falta alguna se devuelven las que se cobraron y
  // sale el mismo 429 del chat, con el límite y cuándo se restablece.
  /** @param courseCohortId curso
   * @param learnerId alumno
   * @param lane límite del curso o techo de la key propia
   * @param count interacciones
   * @return lo cobrado, para devolverlo si el PDF falla */
  public NotebookPdfJobPort.Charge charge(UUID courseCohortId, UUID learnerId, Lane lane, int count) {
    List<Slot> charged = new ArrayList<>(count);
    try {
      for (int i = 0; i < count; i++) {
        charged.add(allowance.consume(courseCohortId, learnerId, lane));
      }
    } catch (RuntimeException exhausted) {
      charged.forEach(allowance::release);
      throw exhausted;
    }
    Slot slot = charged.get(0);
    return new NotebookPdfJobPort.Charge(slot.period(), slot.periodStart(), count);
  }

  /** @param courseCohortId curso
   * @param learnerId alumno
   * @param lane límite del curso o techo de la key propia
   * @param charge lo cobrado, o {@code null} */
  public void release(UUID courseCohortId, UUID learnerId, Lane lane, NotebookPdfJobPort.Charge charge) {
    if (charge == null) {
      return;
    }
    Slot slot = new Slot(courseCohortId, learnerId, charge.period(), charge.periodStart(), lane);
    for (int i = 0; i < charge.count(); i++) {
      allowance.release(slot);
    }
  }

  /** @param courseCohortId curso
   * @param student alumno autenticado
   * @param sourceId fuente PDF
   * @param labelIds etiquetas, puede estar vacía */
  public void label(UUID courseCohortId, CallerIdentity student, UUID sourceId, List<UUID> labelIds) {
    if (!labelIds.isEmpty()) {
      labels.assign(courseCohortId, student, sourceId, labelIds);
    }
  }
}

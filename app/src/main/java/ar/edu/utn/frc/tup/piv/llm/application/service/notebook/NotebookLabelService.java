package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookLabelPort;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookLabel;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Servicio de gestión de etiquetas para las fuentes propias del cuaderno. */
@Service
public class NotebookLabelService {

  /** Persistencia de las etiquetas del alumno. */
  private final NotebookLabelPort labels;

  /** @param labelsParam puerto de persistencia de etiquetas */
  public NotebookLabelService(NotebookLabelPort labelsParam) {
    this.labels = labelsParam;
  }

  /** @param courseCohortId curso
   * @param student alumno
   * @return etiquetas del cuaderno */
  public List<NotebookLabel> list(UUID courseCohortId, CallerIdentity student) {
    return labels.list(courseCohortId, student.delegatedUserId());
  }

  /** @param courseCohortId curso
   * @param student alumno
   * @param name nombre de la etiqueta
   * @param color color opcional
   * @return etiqueta creada o existente */
  public NotebookLabel create(UUID courseCohortId, CallerIdentity student, String name, String color) {
    UUID learnerId = student.delegatedUserId();
    String cleanName = name.strip();
    return labels.findByName(courseCohortId, learnerId, cleanName)
        .orElseGet(() -> labels.insert(courseCohortId, learnerId, cleanName, color));
  }

  /** @param courseCohortId curso
   * @param student alumno
   * @param labelId etiqueta
   * @param name nuevo nombre, o {@code null}
   * @param color nuevo color, o {@code null}
   * @return etiqueta actualizada */
  public NotebookLabel update(UUID courseCohortId, CallerIdentity student, UUID labelId, String name,
      String color) {
    String cleanName = name != null ? name.strip() : null;
    return labels.update(labelId, courseCohortId, student.delegatedUserId(), cleanName, color)
        .orElseThrow(() -> new CodedException(CatalogCodes.LLM_NOTEBOOK_SOURCE_NOT_FOUND,
            "Etiqueta no encontrada"));
  }

  /** @param courseCohortId curso
   * @param student alumno
   * @param labelId etiqueta */
  public void delete(UUID courseCohortId, CallerIdentity student, UUID labelId) {
    if (!labels.delete(labelId, courseCohortId, student.delegatedUserId())) {
      throw new CodedException(CatalogCodes.LLM_NOTEBOOK_SOURCE_NOT_FOUND, "Etiqueta no encontrada");
    }
  }

  /** @param courseCohortId curso
   * @param student alumno
   * @param sourceIds fuentes a consultar
   * @return mapa de ID de fuente a lista de nombres de etiquetas asociadas */
  public Map<UUID, List<String>> labelNamesBySources(UUID courseCohortId, CallerIdentity student,
      List<UUID> sourceIds) {
    return labels.labelNamesBySources(courseCohortId, student.delegatedUserId(), sourceIds);
  }

  /** @param courseCohortId curso
   * @param student alumno
   * @param sourceId fuente
   * @param labelIds etiquetas a asignar */
  public void assign(UUID courseCohortId, CallerIdentity student, UUID sourceId, List<UUID> labelIds) {
    if (!labels.assign(sourceId, courseCohortId, student.delegatedUserId(), labelIds)) {
      throw new CodedException(CatalogCodes.LLM_NOTEBOOK_SOURCE_NOT_FOUND, "Fuente no encontrada");
    }
  }
}

package ar.edu.utn.frc.tup.piv.llm.application.service.generator;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.GeneratorMaterialPort;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.MaterialDocument;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Material que el docente puede elegir al pedir una generación: los documentos
 * activos de su curso-cohorte. Solo lee; no decide quién puede verlos.
 */
@Service
@GenerationJobsEnabled
public class GenerationMaterialService {

  /** Lectura del material del curso. */
  private final GeneratorMaterialPort material;

  /**
   * Crea el servicio.
   *
   * @param materialParam lectura del material del curso
   */
  public GenerationMaterialService(GeneratorMaterialPort materialParam) {
    this.material = materialParam;
  }

  /**
   * Documentos activos del curso-cohorte.
   *
   * @param courseCohortId curso-cohorte
   * @return documentos que se pueden elegir, ordenados por nombre
   */
  public List<MaterialDocument> list(UUID courseCohortId) {
    return material.activeDocuments(courseCohortId);
  }
}

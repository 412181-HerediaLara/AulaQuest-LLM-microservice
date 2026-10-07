package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.application.service.RagIngestionJobService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagReindexService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagVersionActivationService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Arma el {@link RagController.MaterialManagement} inyectable del controller. */
@Configuration
public class RagControllerConfig {

  /** @param reindex fragmentos pendientes de reindexar por documento
   * @param jobs consulta y reintento de trabajos de ingesta
   * @param versionActivation activación/retiro de versiones de material
   * @return los colaboradores de gestión documental agrupados */
  @Bean
  public RagController.MaterialManagement ragMaterialManagement(
      RagReindexService reindex,
      RagIngestionJobService jobs,
      RagVersionActivationService versionActivation) {
    return new RagController.MaterialManagement(reindex, jobs, versionActivation);
  }
}

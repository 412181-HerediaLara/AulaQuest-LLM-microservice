package ar.edu.utn.frc.tup.piv.llm.configuration;

import ar.edu.utn.frc.tup.piv.llm.application.service.openanswer.OpenAnswerCorrectionEnabled;
import ar.edu.utn.frc.tup.piv.llm.application.service.openanswer.ReferenceMaterialService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Avisa al arrancar si el corrector de preguntas abiertas está encendido sin
 * el generador: el material de las preguntas con origin sale de sus borradores
 * aprobados, así que sin él serían {@code NO_SUPPORT} sin otra señal.
 */
@Component
@OpenAnswerCorrectionEnabled
public class OpenAnswerMaterialCheck {

  /** Registro de la clase. */
  private static final Logger LOG = LoggerFactory.getLogger(OpenAnswerMaterialCheck.class);

  /** Material de referencia del corrector. */
  private final ReferenceMaterialService references;

  /** @param referencesParam material de referencia del corrector */
  public OpenAnswerMaterialCheck(ReferenceMaterialService referencesParam) {
    this.references = referencesParam;
  }

  /** Revisa el material una vez que la aplicación terminó de arrancar. */
  @EventListener(ApplicationReadyEvent.class)
  public void check() {
    if (!references.materialAvailable()) {
      LOG.warn(
          "Corrector de preguntas abiertas encendido sin material del generador: hace falta"
              + " LLM_GENERATOR_JOBS_ENABLED=true y LLM_GENERATOR_MATERIAL_SOURCE=rag;"
              + " mientras tanto las preguntas con origin salen NO_SUPPORT y las demás"
              + " buscan el material por enunciado");
    }
  }
}

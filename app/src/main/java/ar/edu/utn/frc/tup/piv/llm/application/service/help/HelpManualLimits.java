package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Límites de la carga de manuales.
 * @param maxFileSizeBytes tamaño máximo del PDF
 */
@Component
public record HelpManualLimits(@Value("${llm.help.manuals.max-file-size-bytes:26214400}") long maxFileSizeBytes) {
}

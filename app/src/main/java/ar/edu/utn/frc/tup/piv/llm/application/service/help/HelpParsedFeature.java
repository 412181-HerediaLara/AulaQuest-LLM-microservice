package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpBlockType;
import java.util.Map;

// Funcionalidad leída de un manual: grupo, clave (ej. "12.2"), título, página
// donde empieza, el texto de cada uno de sus apartados y la ruta de pantalla
// embebida en el PDF (puede ser null).
public record HelpParsedFeature(
    int groupNumber,
    String groupTitle,
    String featureNumber,
    String featureTitle,
    int pageNumber,
    Map<HelpBlockType, String> blocks,
    String route) {
}

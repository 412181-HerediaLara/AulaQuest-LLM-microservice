package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpPublishReport;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpStepDetail;
import java.util.List;

/**
 * Lo que sale de leer el Markdown de un manual.
 *
 * @param features funcionalidades publicables
 * @param stepDetails negritas e imágenes de los pasos
 * @param report reporte de publicación
 */
public record HelpParsedManual(List<HelpParsedFeature> features, List<HelpStepDetail> stepDetails,
    HelpPublishReport report) { }

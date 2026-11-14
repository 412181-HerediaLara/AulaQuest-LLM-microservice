package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpPublishReport;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpStepDetail;
import java.util.List;

public record HelpParsedManual(List<HelpParsedFeature> features, List<HelpStepDetail> stepDetails,
    HelpPublishReport report) { }

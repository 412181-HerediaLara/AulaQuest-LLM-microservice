package ar.edu.utn.frc.tup.piv.llm.domain.help;

import java.util.List;
import java.util.UUID;

public record HelpStepImage(UUID imageId, String altText, List<HelpHighlightZone> zones,
    int width, int height) { }

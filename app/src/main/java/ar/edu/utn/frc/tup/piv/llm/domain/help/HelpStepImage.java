package ar.edu.utn.frc.tup.piv.llm.domain.help;

import java.util.List;
import java.util.UUID;

// Imagen de un paso: id, texto alternativo, zonas a resaltar (vacía si no
// tiene) y tamaño en píxeles.
public record HelpStepImage(UUID imageId, String altText, List<HelpHighlightZone> zones,
    int width, int height) { }

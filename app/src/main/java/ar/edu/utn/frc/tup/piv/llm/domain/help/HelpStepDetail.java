package ar.edu.utn.frc.tup.piv.llm.domain.help;

// Lo que un paso suma al texto plano: funcionalidad, apartado (UBICACION o
// PROCEDIMIENTO), posición desde 0, texto con negrita e imagen (o null).
public record HelpStepDetail(String featureNumber, HelpBlockType blockType, int stepIndex,
    String richText, HelpStepImage image) { }

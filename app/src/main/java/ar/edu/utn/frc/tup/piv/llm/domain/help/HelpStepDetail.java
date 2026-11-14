package ar.edu.utn.frc.tup.piv.llm.domain.help;

public record HelpStepDetail(String featureNumber, HelpBlockType blockType, int stepIndex,
    String richText, HelpStepImage image) { }

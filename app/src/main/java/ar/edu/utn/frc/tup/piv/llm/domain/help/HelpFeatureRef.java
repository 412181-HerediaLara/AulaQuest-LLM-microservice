package ar.edu.utn.frc.tup.piv.llm.domain.help;

/**
 * Funcionalidad de un manual, para armar índices.
 *
 * @param groupNumber número del grupo
 * @param groupTitle título del grupo
 * @param featureNumber clave de la funcionalidad (ej. 12.2)
 * @param featureTitle título de la funcionalidad
 */
public record HelpFeatureRef(
    int groupNumber, String groupTitle, String featureNumber, String featureTitle) {
}

package ar.edu.utn.frc.tup.piv.llm.domain.help;

/**
 * Zona a resaltar sobre la imagen de un paso, en porcentaje de la imagen.
 *
 * @param x borde izquierdo
 * @param y borde superior
 * @param width ancho
 * @param height alto
 */
public record HelpHighlightZone(double x, double y, double width, double height) { }

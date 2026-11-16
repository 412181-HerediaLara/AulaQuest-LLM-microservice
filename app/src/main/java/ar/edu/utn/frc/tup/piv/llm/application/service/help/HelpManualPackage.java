package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import java.util.Map;

/**
 * Contenido de un paquete ZIP de manual ya validado.
 *
 * @param markdown texto de manual.md
 * @param images imágenes del paquete, por nombre de entrada
 */
public record HelpManualPackage(String markdown, Map<String, byte[]> images) { }

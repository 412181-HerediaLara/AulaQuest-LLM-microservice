package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import java.util.UUID;

/** Resumen de despliegue de modelo disponible en la plataforma.
 * @param id identificador del despliegue
 * @param provider proveedor de IA que sirve el modelo
 * @param modelId identificador del modelo en el proveedor
 * @param modelVersion versión del modelo desplegado
 * @param state estado del despliegue (p.ej. habilitado/deshabilitado) */
public record ModelDeploymentSummary(
    UUID id, String provider, String modelId, String modelVersion, String state) { }

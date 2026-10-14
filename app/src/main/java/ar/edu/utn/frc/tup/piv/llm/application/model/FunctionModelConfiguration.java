package ar.edu.utn.frc.tup.piv.llm.application.model;

import java.util.UUID;

/** Deployment assignment and enabled state for one model function.
 * @param modelDeploymentId selected deployment
 * @param enabled whether the function is active */
public record FunctionModelConfiguration(UUID modelDeploymentId, boolean enabled) { }

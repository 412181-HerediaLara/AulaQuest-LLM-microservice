package ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer;

import ar.edu.utn.frc.tup.piv.llm.domain.requiredresource.RequiredResource;
import java.util.UUID;

/** @param resourceType resource kind
 * @param resourceId external resource identity
 * @param courseCohortId course cohort identity
 * @param sourceActive source activity flag
 * @param requiresCalibration calibration requirement flag
 * @param sourceVersion source version */
public record RequiredResourceEvent(RequiredResource.ResourceType resourceType, UUID resourceId,
    UUID courseCohortId, boolean sourceActive, boolean requiresCalibration, long sourceVersion) { }

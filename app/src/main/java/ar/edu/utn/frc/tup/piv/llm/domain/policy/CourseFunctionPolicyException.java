package ar.edu.utn.frc.tup.piv.llm.domain.policy;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.time.Instant;
import java.util.UUID;

// Excepción de política por curso, con baja lógica y auditoría.
// organizationId/courseCohortId identify scope; function identifies the policy.
// policy stores values and pending change; active/pendingRemoval describe state.
// deactivatedAt/deactivatedBy/deactivationReason record the soft deletion.
public record CourseFunctionPolicyException(
    UUID organizationId,
    UUID courseCohortId,
    ModelFunction function,
    FunctionAvailabilityPolicy policy,
    boolean active,
    boolean pendingRemoval,
    Instant deactivatedAt,
    UUID deactivatedBy,
    String deactivationReason) {
}

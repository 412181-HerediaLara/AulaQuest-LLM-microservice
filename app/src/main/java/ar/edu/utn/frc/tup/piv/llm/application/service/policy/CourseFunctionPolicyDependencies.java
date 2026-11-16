package ar.edu.utn.frc.tup.piv.llm.application.service.policy;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseFunctionPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionPolicyHistoryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionPolicyImpactPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.PersonalKeyOrganization;
import java.time.Clock;
import org.springframework.stereotype.Component;

// Dependencies grouped for course-level policy administration.
// Includes persistence, defaults, history, impact, ownership and models.
@Component
public record CourseFunctionPolicyDependencies(
    CourseFunctionPolicyPort coursePolicies,
    FunctionPolicyPort organizationPolicies,
    FunctionPolicyHistoryPort history,
    FunctionPolicyImpactPort impacts,
    PersonalKeyOrganization courseOrganizations,
    FunctionPolicyAvailabilityPorts availabilityPorts,
    Clock clock) { }

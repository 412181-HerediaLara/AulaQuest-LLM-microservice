package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.application.service.policy.CourseFunctionPolicyAdminService;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.CourseFunctionPolicyBulkAdminService;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionPolicyAdminService;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import org.springframework.stereotype.Component;

/**
 * Groups the collaborators of {@link FunctionPolicyController}.
 *
 * @param policies organization policy use cases
 * @param coursePolicies single course exception use cases
 * @param bulkCoursePolicies bulk course exception use cases
 * @param organizations organization scope of the request
 */
@Component
public record FunctionPolicyControllerDependencies(
    FunctionPolicyAdminService policies,
    CourseFunctionPolicyAdminService coursePolicies,
    CourseFunctionPolicyBulkAdminService bulkCoursePolicies,
    OrganizationScopeContext organizations) {
}

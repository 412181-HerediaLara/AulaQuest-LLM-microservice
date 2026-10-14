package ar.edu.utn.frc.tup.piv.fakegateway.identity;

import java.util.Set;

/**
 * Servicio autenticado con Bearer M2M.
 *
 * @param serviceId claim sub (identificador del cliente de servicio)
 * @param audiences claim aud
 * @param scopes claim scope
 */
public record ServiceCaller(String serviceId, Set<String> audiences, Set<String> scopes) implements Caller {
}

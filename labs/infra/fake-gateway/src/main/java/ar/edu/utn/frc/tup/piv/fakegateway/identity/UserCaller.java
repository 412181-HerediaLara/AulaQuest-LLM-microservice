package ar.edu.utn.frc.tup.piv.fakegateway.identity;

import java.util.List;
import java.util.Set;

/**
 * @param userId claim sub
 * @param roles claim roles
 * @param sessionId claim sid
 * @param audiences claim aud
 * @param scopes claim scope
 */
public record UserCaller(String userId, List<String> roles, String sessionId, Set<String> audiences, Set<String> scopes)
        implements Caller {
}

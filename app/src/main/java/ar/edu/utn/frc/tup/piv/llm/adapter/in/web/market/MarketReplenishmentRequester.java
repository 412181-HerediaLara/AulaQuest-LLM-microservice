package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.market;

import ar.edu.utn.frc.tup.p4.authz.PermissionSnapshot;
import ar.edu.utn.frc.tup.p4.authz.PermissionSource;
import ar.edu.utn.frc.tup.p4.authz.PermissionSourceRejectedException;
import ar.edu.utn.frc.tup.p4.authz.UsersUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketChannelCommands.Caller;
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketChannelException;
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketChannelException.Code;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

// Committing cohort capacity is a teacher decision, never a commercial one:
// the approved service only carries it. LLM re-checks the declared teacher
// with what the teacher route requires: effective llm.budget.write in the
// signed organization (Identity, fresh) and a writable membership (Courses,
// with LLM's own token). No delegated-user header, no impersonation.
/** Economic authority of a replenishment Mercado relays (B8, PROPUESTO). */
@Component
@ConditionalOnProperty(name = "llm.credits.market.enabled", havingValue = "true")
public class MarketReplenishmentRequester {
  /** Same capability the teacher route requires. */
  static final String BUDGET_WRITE = "llm.budget.write";
  /** Fresh effective permissions from Identity. */
  private final PermissionSource permissions;
  /** Current Courses membership. */
  private final CourseMembershipPort memberships;

  /** @param permissionsParam fresh effective permissions
   * @param membershipsParam current Courses membership */
  public MarketReplenishmentRequester(PermissionSource permissionsParam, CourseMembershipPort membershipsParam) {
    permissions = permissionsParam;
    memberships = membershipsParam;
  }

  /** @param caller verified technical caller and its signed organization
   * @param cohort cohort of the pool
   * @param requester teacher the caller declares as the author of the decision
   * @throws MarketChannelException unless the teacher could do it directly */
  public void require(Caller caller, UUID cohort, UUID requester) {
    PermissionSnapshot snapshot;
    try {
      snapshot = permissions.load(requester);
    } catch (UsersUnavailableException | PermissionSourceRejectedException unavailable) {
      // Nothing was written yet: an identical retry is safe.
      throw new MarketChannelException(Code.REQUESTER_UNVERIFIABLE, unavailable);
    }
    if (snapshot == null || !caller.organization().equals(snapshot.organizationId())
        || snapshot.permissions() == null || !snapshot.permissions().contains(BUDGET_WRITE)) {
      throw new MarketChannelException(Code.REQUESTER_NOT_AUTHORIZED);
    }
    CourseMembershipPort.Membership membership;
    try {
      membership = memberships.membership(cohort, requester, caller.identity());
    } catch (CodedException failure) {
      // Courses answers 4xx for someone outside the cohort: a business denial.
      throw new MarketChannelException(CatalogCodes.FORBIDDEN.equals(failure.code())
          ? Code.REQUESTER_NOT_AUTHORIZED : Code.REQUESTER_UNVERIFIABLE, failure);
    }
    if (membership == null || !membership.canMutate()) {
      throw new MarketChannelException(Code.REQUESTER_NOT_AUTHORIZED);
    }
  }
}

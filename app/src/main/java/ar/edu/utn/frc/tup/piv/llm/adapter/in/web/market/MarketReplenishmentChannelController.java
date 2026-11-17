package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.market;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.market.MarketChannelAuthorization.Capability;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.market.MarketChannelDtos.ReplenishRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.market.MarketChannelDtos.ReplenishmentResponse;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CreditProvenancePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FundingRequestPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketChannelException;
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketChannelException.Code;
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketPoolReplenishmentService;
import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

// Mercado relays a teacher's request to add packages to the pool its offer
// already uses. Own authority (llm.credits.market.replenish-authority, empty
// by default: 403 until agreed and configured); LLM re-verifies the declared
// teacher before committing capacity, with the teacher route's use case.
/** Candidate B8 operation 8 (PROPUESTO, NO APROBADO, DESHABILITADO). */
@RestController
@ConditionalOnProperty(name = "llm.credits.market.enabled", havingValue = "true")
@RequestMapping("/api/llm/internal/v1/credit-market")
public class MarketReplenishmentChannelController {
  /** Largest public reason. */
  private static final int MAX_TEXT = 200;
  /** Fail-closed technical authorization. */
  private final MarketChannelAuthorization authorization;
  /** Teacher authority behind the relayed decision. */
  private final MarketReplenishmentRequester requester;
  /** Shared replenishment use case. */
  private final MarketPoolReplenishmentService service;

  /** @param authorizationParam technical authorization
   * @param requesterParam teacher authority verification
   * @param serviceParam replenishment use case */
  public MarketReplenishmentChannelController(MarketChannelAuthorization authorizationParam,
      MarketReplenishmentRequester requesterParam, MarketPoolReplenishmentService serviceParam) {
    authorization = authorizationParam;
    requester = requesterParam;
    service = serviceParam;
  }

  /** @param pool pool the offer already uses
   * @param body tenant, cohort, offer, package, increment, version, teacher
   * @param request current request
   * @return the replenishment and the pool right after it */
  @PostMapping("/pools/{capacity_pool_id}/replenishments")
  public ReplenishmentResponse replenish(@PathVariable("capacity_pool_id") UUID pool, @RequestBody ReplenishRequest body,
      HttpServletRequest request) {
    // Identity first: an unapproved caller learns nothing about the body.
    var caller = authorization.require(request, Capability.REPLENISH, body.organization());
    // An absent whole number arrives as zero: both are invalid.
    if (body.cohort() == null || body.replenishment() == null || body.requestedBy() == null
        || !positive(body.packageCredits()) || !positive(body.additionalPackages()) || !positive(body.expectedVersion())
        || body.evidence() != null && body.evidence().length() > MAX_TEXT) {
      throw new MarketChannelException(Code.INVALID_REQUEST);
    }
    requester.require(caller, body.cohort(), body.requestedBy());
    String evidence = body.evidence() == null || body.evidence().isBlank()
        ? "market-replenishment:" + body.replenishment() : body.evidence();
    var context = new FundingRequestPort.Context(new CreditProvenancePort.Checkpoint(caller.scope(body.cohort()), evidence,
        caller.requestId(), caller.traceparent()), body.requestedBy(), body.replenishment());
    return MarketChannelDtos.replenishment(body.replenishment(), service.replenish(new MarketPoolReplenishmentService.Request(context,
        caller.service(), pool, body.offer(), body.packageCredits(), body.additionalPackages(), body.expectedVersion())));
  }

  private static boolean positive(Long value) {
    return value != null && value > 0;
  }
}

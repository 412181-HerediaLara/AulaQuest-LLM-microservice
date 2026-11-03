package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.market;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.market.MarketChannelAuthorization.Capability;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.market.MarketChannelDtos.CloseRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.market.MarketChannelDtos.LinkPoolRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.market.MarketChannelDtos.OrderResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.market.MarketChannelDtos.PoolResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.market.MarketChannelDtos.ReserveRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.market.MarketChannelDtos.SettlementRequest;
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketChannelCommands;
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketCreditChannelService;
import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Candidate B8 routes (PROPUESTO, NO APROBADO, DESHABILITADO). No bean
 * exists unless {@code llm.credits.market.enabled=true}; even then every
 * call is denied until callers and authorities are configured. */
@RestController
@ConditionalOnProperty(name = "llm.credits.market.enabled", havingValue = "true")
@RequestMapping("/api/llm/internal/v1/credit-market")
public class MarketCreditChannelController {
  /** Candidate contract identifier echoed in every response. */
  static final String CONTRACT = "b8-candidate-1";
  /** Cohort query parameter. */
  private static final String COHORT = "cohort_id";
  /** Order path variable. */
  private static final String ORDER_PATH = "order_id";
  /** Pool path variable. */
  private static final String POOL_PATH = "capacity_pool_id";
  /** Fail-closed technical authorization. */
  private final MarketChannelAuthorization authorization;
  /** B8 channel over the B7 core. */
  private final MarketCreditChannelService service;

  /** @param authorizationParam technical authorization
   * @param serviceParam B8 application service */
  public MarketCreditChannelController(MarketChannelAuthorization authorizationParam,
      MarketCreditChannelService serviceParam) {
    authorization = authorizationParam;
    service = serviceParam;
  }

  /** @param body offer, cohort and package
   * @param request current request
   * @return linked pool */
  @PostMapping("/pools/link")
  public PoolResponse link(@RequestBody LinkPoolRequest body, HttpServletRequest request) {
    var caller = authorization.require(request, Capability.POOL, body.organization());
    return MarketChannelDtos.pool(service.link(caller,
        new MarketChannelCommands.PoolLink(body.cohort(), body.offer(), body.credits())));
  }

  /** @param pool capacity pool
   * @param cohort pool cohort
   * @param request current request
   * @return pool state */
  @GetMapping("/pools/{capacity_pool_id}")
  public PoolResponse pool(@PathVariable(POOL_PATH) UUID pool, @RequestParam(COHORT) UUID cohort,
      HttpServletRequest request) {
    var caller = authorization.require(request, Capability.POOL);
    return MarketChannelDtos.pool(service.pool(caller, cohort, pool));
  }

  /** @param pool capacity pool
   * @param body tenant and cohort
   * @param request current request
   * @return requested or effective closure */
  @PostMapping("/pools/{capacity_pool_id}/closure-requests")
  public PoolResponse close(@PathVariable(POOL_PATH) UUID pool, @RequestBody CloseRequest body,
      HttpServletRequest request) {
    var caller = authorization.require(request, Capability.POOL, body.organization());
    return MarketChannelDtos.pool(service.close(caller, body.cohort(), pool));
  }

  /** @param order stable Mercado order reference (UUID)
   * @param body immutable order terms
   * @param request current request
   * @return durable reservation */
  @PutMapping("/orders/{order_id}/reservation")
  public OrderResponse reserve(@PathVariable(ORDER_PATH) UUID order, @RequestBody ReserveRequest body,
      HttpServletRequest request) {
    var caller = authorization.require(request, Capability.PURCHASE, body.organization());
    var view = service.reserve(caller, new MarketChannelCommands.Reservation(body.cohort(), order.toString(),
        body.offer(), body.pool(), body.student(), body.credits()));
    return MarketChannelDtos.order(caller.organization(), order.toString(), view);
  }

  /** @param order stable Mercado order reference
   * @param cohort bound cohort
   * @param request current request
   * @return durable order, reservation and delivery */
  @GetMapping("/orders/{order_id}")
  public OrderResponse order(@PathVariable(ORDER_PATH) UUID order, @RequestParam(COHORT) UUID cohort,
      HttpServletRequest request) {
    var caller = authorization.require(request, Capability.PURCHASE);
    return MarketChannelDtos.order(caller.organization(), order.toString(),
        service.order(caller, cohort, order.toString()));
  }

  /** @param order stable Mercado order reference
   * @param body declared hold and optional reservation
   * @param request current request
   * @return delivered order */
  @PostMapping("/orders/{order_id}/delivery")
  public OrderResponse deliver(@PathVariable(ORDER_PATH) UUID order, @RequestBody SettlementRequest body,
      HttpServletRequest request) {
    var caller = authorization.require(request, Capability.PURCHASE, body.organization());
    var view = service.credit(caller, settlement(order, body));
    return MarketChannelDtos.order(caller.organization(), order.toString(), view);
  }

  /** @param order stable Mercado order reference
   * @param body declared hold, if any, and optional reservation
   * @param request current request
   * @return cancelled or unchanged terminal order */
  @PostMapping("/orders/{order_id}/cancellation")
  public OrderResponse cancel(@PathVariable(ORDER_PATH) UUID order, @RequestBody SettlementRequest body,
      HttpServletRequest request) {
    var caller = authorization.require(request, Capability.PURCHASE, body.organization());
    var view = service.cancel(caller, settlement(order, body));
    return MarketChannelDtos.order(caller.organization(), order.toString(), view);
  }

  private static MarketChannelCommands.Settlement settlement(UUID order, SettlementRequest body) {
    return new MarketChannelCommands.Settlement(body.cohort(), order.toString(), body.reservation(), body.hold());
  }
}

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
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketChannelException;
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketChannelException.Code;
import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import java.time.Instant;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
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
  /** Maximum size of public reasons and references. */
  private static final int MAX_TEXT = 200;
  /** Candidate contract identifier echoed in every response. */
  static final String CONTRACT = "b8-candidate-2";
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
  /** Gate for the compensation contract, independent of ordinary B8 sales. */
  private final boolean finality;

  /** @param authorizationParam technical authorization
   * @param serviceParam B8 application service */
  public MarketCreditChannelController(MarketChannelAuthorization authorizationParam,
      MarketCreditChannelService serviceParam) {
    this(authorizationParam, serviceParam, false);
  }

  /** @param authorizationParam technical authorization
   * @param serviceParam B8 application service
   * @param finalityParam compensation rollout */
  @Autowired
  public MarketCreditChannelController(MarketChannelAuthorization authorizationParam,
      MarketCreditChannelService serviceParam, @Value("${llm.credits.market.finality-enabled:false}") boolean finalityParam) {
    authorization = authorizationParam;
    service = serviceParam;
    finality = finalityParam;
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

  /** @param order stable Mercado order reference
   * @param body compatible closure request
   * @param request current request
   * @return terminal proof for the refund coordinator */
  @PostMapping("/orders/{order_id}/closure")
  public FinalityResponse closeOrder(@PathVariable(ORDER_PATH) UUID order, @RequestBody ClosureBody body,
      HttpServletRequest request) {
    requireFinality();
    var caller = authorization.require(request, Capability.PURCHASE);
    if (!("b8-candidate-1".equals(body.version()) || CONTRACT.equals(body.version())) || body.hold() == null
        || body.reason() == null || body.reason().isBlank() || body.reason().length() > MAX_TEXT) {
      throw new MarketChannelException(Code.INVALID_REQUEST);
    }
    var proof = service.closeUndelivered(caller, body.cohort(), order.toString(), body.hold(), body.reason());
    return new FinalityResponse(CONTRACT, order, proof.reservation(), proof.kind(), proof.at(), proof.proof(), proof.hold());
  }

  /** @param order stable Mercado order reference
   * @param cohort bound cohort
   * @param request current request
   * @return persisted proof */
  @GetMapping("/orders/{order_id}/disposition")
  public FinalityResponse disposition(@PathVariable(ORDER_PATH) UUID order, @RequestParam(COHORT) UUID cohort,
      HttpServletRequest request) {
    requireFinality();
    var caller = authorization.require(request, Capability.PURCHASE);
    var proof = service.disposition(caller, cohort, order.toString());
    return new FinalityResponse(CONTRACT, order, proof.reservation(), proof.kind(), proof.at(), proof.proof(), proof.hold());
  }

  private void requireFinality() {
    if (!finality) {
      throw new MarketChannelException(Code.ORDER_NOT_FOUND);
    }
  }

  /** @param version request contract version
   * @param cohort optional cohort assertion
   * @param hold exact Accounting hold
   * @param reason terminal closure cause */
  public record ClosureBody(@JsonProperty("contract_version") String version, @JsonProperty(COHORT) UUID cohort,
      @JsonProperty("hold_id") String hold, String reason) { }

  /** @param version emitted contract version
   * @param order Mercado order reference
   * @param reservation financial reservation
   * @param state terminal disposition
   * @param at durable decision time
   * @param proof immutable disposition identity
   * @param hold verified Accounting hold */
  public record FinalityResponse(@JsonProperty("contract_version") String version, @JsonProperty(ORDER_PATH) UUID order,
      @JsonProperty("reservation_id") UUID reservation, String state, @JsonProperty("closed_at") Instant at,
      @JsonProperty("proof_id") UUID proof, @JsonProperty("hold_id") String hold) { }

  private static MarketChannelCommands.Settlement settlement(UUID order, SettlementRequest body) {
    return new MarketChannelCommands.Settlement(body.cohort(), order.toString(), body.reservation(), body.hold());
  }
}

package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.DeclareFunds;
import ar.edu.utn.frc.tup.piv.llm.application.model.FundsBalance;
import ar.edu.utn.frc.tup.piv.llm.application.model.ProviderBalance;
import ar.edu.utn.frc.tup.piv.llm.application.model.ProviderFundsEntry;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiConsumptionQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiConsumptionQueryPort.PeriodSpend;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiProviderFundsPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EnabledModelDeploymentPort;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.ConsumptionFilter;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.FundsAmount;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.InvalidConsumptionParameterException;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.UnknownConsumptionProviderException;
import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.stereotype.Service;

// Desde 2026-10-23 el saldo de un proveedor es la suma de sus keys globales
// y de curso: varias cuentas comparten protocolo (Groq, OpenRouter y OpenAI
// son openai-compatible) y un saldo por protocolo las mezclaba. Lo consumido
// sin key va aparte, sin saldo. La carga por proveedor queda por
// compatibilidad y ya no cambia ningún saldo.
/** Saldo por proveedor, sumado desde sus keys. */
@Service
public class AiProviderFundsService {
  /** Nombre del campo motivo, en el cable y en el JSON guardado. */
  private static final String REASON = "reason";
  /** Largo maximo del motivo, el de la columna. */
  private static final int MAX_REASON_LENGTH = 500;
  /** Lecturas agregadas del registro de llamadas. */
  private final AiConsumptionQueryPort queries;
  /** Fondos declarados por proveedor. */
  private final AiProviderFundsPort funds;
  /** Despliegues, para reconocer proveedores aun sin uso. */
  private final EnabledModelDeploymentPort deployments;
  /** Nombres para mostrar de los proveedores. */
  private final ProviderNames names;
  /** Idempotencia y auditoria de la carga. */
  private final FundsBookkeeping bookkeeping;
  /** Saldo de cada key. */
  private final AiCredentialFundsService credentialFunds;
  /** Reloj que fecha la carga. */
  private final Clock clock;

  // Lecturas del registro de llamadas, fondos declarados, despliegues (para
  // reconocer proveedores sin uso), nombres, idempotencia y auditoria, reloj
  // y el saldo de cada key. Único constructor: Spring lo usa aunque no sea
  // público.
  AiProviderFundsService(
      AiConsumptionQueryPort queriesParam,
      AiProviderFundsPort fundsParam,
      EnabledModelDeploymentPort deploymentsParam,
      ProviderNames namesParam,
      FundsBookkeeping bookkeepingParam,
      Clock clockParam,
      AiCredentialFundsService credentialFundsParam) {
    this.queries = queriesParam;
    this.funds = fundsParam;
    this.deployments = deploymentsParam;
    this.names = namesParam;
    this.bookkeeping = bookkeepingParam;
    this.clock = clockParam;
    this.credentialFunds = credentialFundsParam;
  }

  /** @param includeNonAi si cuenta el consumo de cursos sin IA
   * @return un item por proveedor con keys globales o de curso, o con consumo
   *     sin key; ordenados por clave */
  public List<ProviderBalance> providers(boolean includeNonAi) {
    return aggregate(credentialFunds.credentials(includeNonAi), includeNonAi);
  }

  /** @param filter período del gasto y si cuenta el consumo de cursos sin IA
   * @return el saldo de cada proveedor con lo que gastaron sus keys en el
   *     período y lo que gastó sin key; el saldo no depende del período */
  public List<ProviderSpend> providersInPeriod(ConsumptionFilter filter) {
    var keys = credentialFunds.credentials(filter.includeNonAi());
    List<UUID> ids = keys.stream().map(AiCredentialFundsService.CredentialBalance::credentialId).toList();
    PeriodSpend spent = queries.spentInPeriod(filter, ids);
    Map<String, BigDecimal> byProvider = new HashMap<>();
    for (var key : keys) {
      byProvider.merge(key.providerKey(),
          spent.byCredential().getOrDefault(key.credentialId(), BigDecimal.ZERO), BigDecimal::add);
    }
    return aggregate(keys, filter.includeNonAi()).stream()
        .map(provider -> new ProviderSpend(provider,
            byProvider.getOrDefault(provider.providerKey(), zero()),
            spent.withoutCredential().getOrDefault(provider.providerKey(), zero())))
        .toList();
  }

  private List<ProviderBalance> aggregate(List<AiCredentialFundsService.CredentialBalance> keys,
      boolean includeNonAi) {
    Map<String, ProviderTotals> totals = new TreeMap<>();
    for (var key : keys) {
      totals.computeIfAbsent(key.providerKey(), ProviderTotals::forProvider).add(key);
    }
    queries.consumedWithoutCredential(includeNonAi).forEach((provider, cost) -> {
      if (cost.signum() > 0) {
        totals.computeIfAbsent(provider, ProviderTotals::forProvider).addWithoutKey(cost);
      }
    });
    return totals.entrySet().stream()
        .map(item -> item.getValue().balance(item.getKey(), names.displayName(item.getKey())))
        .toList();
  }

  /** @param includeNonAi si cuenta el consumo de cursos sin IA
   * @return la suma del saldo y del consumo de las keys de los proveedores con uso,
   *     y cuántos de ellos nunca declararon fondos */
  public FundsBalance balance(boolean includeNonAi) {
    BigDecimal funded = BigDecimal.ZERO;
    BigDecimal consumed = BigDecimal.ZERO;
    int undeclared = 0;
    for (ProviderBalance provider : providers(includeNonAi)) {
      funded = funded.add(provider.fundedUsd());
      consumed = consumed.add(provider.consumedUsd());
      // ponytail: "uso" = costo > 0; un proveedor con llamadas gratis no se cuenta.
      if (provider.lastUpdate() == null
          && provider.consumedUsd().add(provider.keys().withoutKeyUsd()).signum() > 0) {
        undeclared++;
      }
    }
    return new FundsBalance(funded, consumed, undeclared);
  }

  /** Declara el total aportado vigente de un proveedor. Repetir el pedido con
   * la misma clave y el mismo contenido devuelve el mismo resultado.
   * @param command pedido, sin validar
   * @return el saldo del proveedor tras la carga
   * @throws UnknownConsumptionProviderException si el proveedor no se conoce */
  public ProviderBalance declareFunds(DeclareFunds command) {
    String key = normalize(command.providerKey());
    BigDecimal amount = FundsAmount.parse(command.amountUsd());
    String reason = requireReason(command.reason());
    CallerIdentity actor = command.actor();
    UUID author = requireAuthor(actor);
    Optional<JsonNode> replayed =
        bookkeeping.replay(actor, command.idempotencyKey(), hash(key, amount, reason));
    if (replayed.isPresent()) {
      return current(replayed.get().path("provider_key").asText(key));
    }
    try {
      requireKnown(key);
      var entry = new ProviderFundsEntry(UUID.randomUUID(), key, amount, reason, author, clock.instant());
      bookkeeping.commit(() -> funds.append(entry), actor, command.idempotencyKey(), entry,
          bookkeeping.newNode().put("provider_key", key));
      return current(key);
    } catch (RuntimeException exception) {
      bookkeeping.release(actor, command.idempotencyKey());
      throw exception;
    }
  }

  private ProviderBalance current(String key) {
    return providers(false).stream().filter(item -> item.providerKey().equals(key)).findFirst()
        .orElseGet(() -> new ProviderBalance(key, names.displayName(key), zero(), zero(), null));
  }

  private static BigDecimal zero() {
    return BigDecimal.ZERO.setScale(FundsAmount.MAX_DECIMALS);
  }

  private void requireKnown(String key) {
    Set<String> known = new HashSet<>();
    queries.consumedByProvider(true).forEach(usage -> known.add(usage.provider()));
    deployments.listEnabledDeployments().forEach(deployment -> known.add(normalize(deployment.provider())));
    if (!known.contains(key)) {
      throw new UnknownConsumptionProviderException(key);
    }
  }

  private static String normalize(String providerKey) {
    return providerKey == null ? "" : providerKey.trim().toLowerCase(Locale.ROOT);
  }

  private static String requireReason(String reason) {
    if (reason == null || reason.isBlank()) {
      throw new InvalidConsumptionParameterException(REASON, "reason es obligatorio");
    }
    if (reason.length() > MAX_REASON_LENGTH) {
      throw new InvalidConsumptionParameterException(
          REASON, "reason admite como maximo " + MAX_REASON_LENGTH + " caracteres");
    }
    return reason.trim();
  }

  private static UUID requireAuthor(CallerIdentity actor) {
    if (actor == null || actor.delegatedUserId() == null) {
      throw new CodedException(
          CatalogCodes.LLM_DELEGATED_IDENTITY_INVALID, "Falta la identidad del administrador");
    }
    return actor.delegatedUserId();
  }

  private static String hash(String key, BigDecimal amount, String reason) {
    try {
      byte[] digest =
          MessageDigest.getInstance("SHA-256")
              .digest((key + "|" + amount.toPlainString() + "|" + reason).getBytes(StandardCharsets.UTF_8));
      return HexFormat.of().formatHex(digest);
    } catch (NoSuchAlgorithmException exception) {
      throw new IllegalStateException("SHA-256 no disponible", exception);
    }
  }

  /** @param balance saldo del proveedor: la suma de sus keys
   * @param periodSpentUsd lo que gastaron sus keys en el período
   * @param periodWithoutKeyUsd lo que gastó sin key en el período */
  public record ProviderSpend(ProviderBalance balance, BigDecimal periodSpentUsd,
      BigDecimal periodWithoutKeyUsd) { }

  /** Suma de las keys de un proveedor. */
  private static final class ProviderTotals {
    /** Saldo cargado de sus keys. */
    private BigDecimal funded = zero();
    /** Consumo de sus keys. */
    private BigDecimal consumed = zero();
    /** Consumo sin key. */
    private BigDecimal withoutKey = zero();
    /** Keys que suma. */
    private int keys;
    /** Movimiento más reciente. */
    private ProviderFundsEntry latest;

    void add(AiCredentialFundsService.CredentialBalance key) {
      funded = funded.add(key.fundedUsd());
      consumed = consumed.add(key.consumedUsd());
      keys++;
      ProviderFundsEntry update = key.lastUpdate();
      if (update != null && (latest == null || update.createdAt().isAfter(latest.createdAt()))) {
        latest = update;
      }
    }

    static ProviderTotals forProvider(String providerKey) {
      return new ProviderTotals();
    }

    void addWithoutKey(BigDecimal cost) {
      withoutKey = withoutKey.add(cost);
    }

    ProviderBalance balance(String providerKey, String displayName) {
      return new ProviderBalance(providerKey, displayName, funded, consumed, latest,
          new ProviderBalance.ProviderKeys(keys, withoutKey));
    }
  }
}

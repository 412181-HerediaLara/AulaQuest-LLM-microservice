package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.DeclareFunds;
import ar.edu.utn.frc.tup.piv.llm.application.model.FundsBalance;
import ar.edu.utn.frc.tup.piv.llm.application.model.ProviderBalance;
import ar.edu.utn.frc.tup.piv.llm.application.model.ProviderFundsEntry;
import ar.edu.utn.frc.tup.piv.llm.application.model.ProviderUsage;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiConsumptionQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiProviderFundsPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EnabledModelDeploymentPort;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.FundsAmount;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.InvalidConsumptionParameterException;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.UnknownConsumptionProviderException;
import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Saldo por proveedor y carga de fondos del administrador.
 * El saldo es lo declarado menos lo consumido; la consulta en vivo al
 * proveedor no existe todavia, por lo que todo saldo es el declarado. */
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
  /** Reloj que fecha la carga. */
  private final Clock clock;

  /** @param queriesParam lecturas agregadas del registro de llamadas
   * @param fundsParam fondos declarados por proveedor
   * @param deploymentsParam despliegues de modelos
   * @param namesParam nombres para mostrar
   * @param bookkeepingParam idempotencia y auditoria
   * @param clockParam reloj UTC */
  public AiProviderFundsService(
      AiConsumptionQueryPort queriesParam,
      AiProviderFundsPort fundsParam,
      EnabledModelDeploymentPort deploymentsParam,
      ProviderNames namesParam,
      FundsBookkeeping bookkeepingParam,
      Clock clockParam) {
    this.queries = queriesParam;
    this.funds = fundsParam;
    this.deployments = deploymentsParam;
    this.names = namesParam;
    this.bookkeeping = bookkeepingParam;
    this.clock = clockParam;
  }

  /** @param includeNonAi si cuenta el consumo de cursos sin IA
   * @return un item por proveedor con uso; los sin uso no aparecen */
  public List<ProviderBalance> providers(boolean includeNonAi) {
    var latest = funds.latestByProvider();
    return queries.consumedByProvider(includeNonAi).stream()
        .map(usage -> balance(usage.provider(), usage.costUsd(), latest.get(usage.provider())))
        .toList();
  }

  /** @param includeNonAi si cuenta el consumo de cursos sin IA
   * @return la suma de lo declarado y lo consumido de los proveedores con uso */
  public FundsBalance balance(boolean includeNonAi) {
    BigDecimal funded = BigDecimal.ZERO;
    BigDecimal consumed = BigDecimal.ZERO;
    for (ProviderBalance provider : providers(includeNonAi)) {
      funded = funded.add(provider.fundedUsd());
      consumed = consumed.add(provider.consumedUsd());
    }
    return new FundsBalance(funded, consumed);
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
      return fromStored(replayed.get());
    }
    try {
      List<ProviderUsage> usage = queries.consumedByProvider(false);
      requireKnown(key);
      var entry = new ProviderFundsEntry(UUID.randomUUID(), key, amount, reason, author, clock.instant());
      ProviderBalance result = balance(key, consumedBy(key, usage), entry);
      bookkeeping.commit(() -> funds.append(entry), actor, command.idempotencyKey(), entry, store(result));
      return result;
    } catch (RuntimeException exception) {
      bookkeeping.release(actor, command.idempotencyKey());
      throw exception;
    }
  }

  private ProviderBalance balance(String key, BigDecimal consumed, ProviderFundsEntry latest) {
    BigDecimal funded = latest == null ? BigDecimal.ZERO.setScale(FundsAmount.MAX_DECIMALS) : latest.amountUsd();
    return new ProviderBalance(key, names.displayName(key), funded, consumed, latest);
  }

  private static BigDecimal consumedBy(String key, List<ProviderUsage> usage) {
    return usage.stream()
        .filter(item -> item.provider().equals(key))
        .map(ProviderUsage::costUsd)
        .findFirst()
        .orElse(BigDecimal.ZERO);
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

  private JsonNode store(ProviderBalance result) {
    var entry = result.lastUpdate();
    return bookkeeping
        .newNode()
        .put("id", entry.id().toString())
        .put("provider_key", result.providerKey())
        .put("amount_usd", entry.amountUsd().toPlainString())
        .put("consumed_usd", result.consumedUsd().toPlainString())
        .put(REASON, entry.reason())
        .put("created_by", entry.createdBy().toString())
        .put("created_at", entry.createdAt().toString());
  }

  private ProviderBalance fromStored(JsonNode node) {
    String key = node.get("provider_key").asText();
    var entry =
        new ProviderFundsEntry(
            UUID.fromString(node.get("id").asText()),
            key,
            new BigDecimal(node.get("amount_usd").asText()),
            node.get(REASON).asText(),
            UUID.fromString(node.get("created_by").asText()),
            Instant.parse(node.get("created_at").asText()));
    return balance(key, new BigDecimal(node.get("consumed_usd").asText()), entry);
  }
}

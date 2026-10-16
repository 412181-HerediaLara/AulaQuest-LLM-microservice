package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.ProviderFundsEntry;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiConsumptionQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiProviderFundsPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiProviderFundsPort.GlobalKey;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.FundsAmount;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.InvalidConsumptionParameterException;
import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Fondos por key (tarea 10131, decisión del 16/10): con varias cuentas del
 * mismo proveedor ("Groq A" y "Groq B") el saldo por proveedor las mezclaba.
 * Solo las keys globales, que paga la plataforma; las keys propias de un
 * docente las paga su cuenta. El consumo sale de {@code
 * ai_call_log.credential_id}, que el Gateway completa desde la HU 10113. */
@Service
public class AiCredentialFundsService {
  /** Campo del motivo, en errores y en la respuesta guardada. */
  private static final String REASON = "reason";

  /** Largo máximo del motivo, como en la carga por proveedor. */
  private static final int MAX_REASON_LENGTH = 500;

  /** Fondos declarados. */
  private final AiProviderFundsPort funds;

  /** Consumo registrado. */
  private final AiConsumptionQueryPort queries;

  /** Idempotencia y auditoría, compartidas con la carga por proveedor. */
  private final FundsBookkeeping bookkeeping;

  /** Reloj UTC. */
  private final Clock clock;

  /** @param fundsParam fondos declarados
   * @param queriesParam consumo registrado
   * @param bookkeepingParam idempotencia y auditoría
   * @param clockParam reloj UTC */
  public AiCredentialFundsService(AiProviderFundsPort fundsParam, AiConsumptionQueryPort queriesParam,
      FundsBookkeeping bookkeepingParam, Clock clockParam) {
    this.funds = fundsParam;
    this.queries = queriesParam;
    this.bookkeeping = bookkeepingParam;
    this.clock = clockParam;
  }

  /** @param includeNonAi si cuenta el consumo de cursos sin IA
   * @return el saldo de cada key global activa */
  public List<CredentialBalance> credentials(boolean includeNonAi) {
    Map<UUID, ProviderFundsEntry> latest = funds.latestByCredential();
    Map<UUID, BigDecimal> consumed = queries.consumedByCredential(includeNonAi);
    return funds.globalKeys().stream()
        .map(key -> balance(key, consumed.getOrDefault(key.id(), BigDecimal.ZERO), latest.get(key.id())))
        .toList();
  }

  // Declara el total aportado vigente de una key global. Repetir el pedido con
  // la misma clave y el mismo contenido devuelve el mismo resultado.
  /** @param credentialId key global
   * @param amountUsd monto, como texto
   * @param reason motivo
   * @param idempotencyKey clave de idempotencia
   * @param actor administrador
   * @return el saldo de la key tras la carga */
  public CredentialBalance declare(UUID credentialId, String amountUsd, String reason, UUID idempotencyKey,
      CallerIdentity actor) {
    BigDecimal amount = FundsAmount.parse(amountUsd);
    String why = requireReason(reason);
    UUID author = actor == null ? null : actor.delegatedUserId();
    if (author == null) {
      throw new InvalidConsumptionParameterException("actor", "Falta la identidad del administrador");
    }
    String hash = hash(credentialId, amount, why);
    Optional<JsonNode> replayed = bookkeeping.replay(actor, idempotencyKey, hash);
    if (replayed.isPresent()) {
      return fromStored(replayed.get());
    }
    try {
      GlobalKey key = funds.globalKeys().stream().filter(k -> k.id().equals(credentialId)).findFirst()
          .orElseThrow(() -> new ResourceNotFoundException("La key global no existe"));
      var entry = new ProviderFundsEntry(UUID.randomUUID(), key.providerKey(), amount, why, author, clock.instant());
      var result = balance(key, queries.consumedByCredential(false).getOrDefault(credentialId, BigDecimal.ZERO),
          entry);
      bookkeeping.commit(() -> funds.appendForCredential(entry, credentialId), actor, idempotencyKey, entry,
          store(result));
      return result;
    } catch (RuntimeException exception) {
      bookkeeping.release(actor, idempotencyKey);
      throw exception;
    }
  }

  private static CredentialBalance balance(GlobalKey key, BigDecimal consumed, ProviderFundsEntry latest) {
    BigDecimal funded = latest == null ? BigDecimal.ZERO.setScale(FundsAmount.MAX_DECIMALS) : latest.amountUsd();
    return new CredentialBalance(key.id(), key.providerKey(), key.displayName(), funded, consumed, latest);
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

  private static String hash(UUID credentialId, BigDecimal amount, String reason) {
    try {
      byte[] digest = MessageDigest.getInstance("SHA-256").digest(
          ("credential:" + credentialId + "|" + amount.toPlainString() + "|" + reason)
              .getBytes(StandardCharsets.UTF_8));
      return HexFormat.of().formatHex(digest);
    } catch (NoSuchAlgorithmException exception) {
      throw new IllegalStateException("SHA-256 no disponible", exception);
    }
  }

  private JsonNode store(CredentialBalance result) {
    var entry = result.lastUpdate();
    return bookkeeping.newNode()
        .put("id", entry.id().toString())
        .put("credential_id", result.credentialId().toString())
        .put("provider_key", result.providerKey())
        .put("display_name", result.displayName())
        .put("amount_usd", entry.amountUsd().toPlainString())
        .put("consumed_usd", result.consumedUsd().toPlainString())
        .put(REASON, entry.reason())
        .put("created_by", entry.createdBy().toString())
        .put("created_at", entry.createdAt().toString());
  }

  private static CredentialBalance fromStored(JsonNode node) {
    UUID credentialId = UUID.fromString(node.get("credential_id").asText());
    var key = new GlobalKey(credentialId, node.get("provider_key").asText(), node.get("display_name").asText());
    var entry = new ProviderFundsEntry(UUID.fromString(node.get("id").asText()), key.providerKey(),
        new BigDecimal(node.get("amount_usd").asText()), node.get(REASON).asText(),
        UUID.fromString(node.get("created_by").asText()), Instant.parse(node.get("created_at").asText()));
    return balance(key, new BigDecimal(node.get("consumed_usd").asText()), entry);
  }

  /** @param credentialId key global
   * @param providerKey protocolo
   * @param displayName nombre visible
   * @param fundedUsd total aportado vigente
   * @param consumedUsd consumo registrado con esa key
   * @param lastUpdate última carga, o {@code null} si nunca se declaró */
  public record CredentialBalance(UUID credentialId, String providerKey, String displayName, BigDecimal fundedUsd,
      BigDecimal consumedUsd, ProviderFundsEntry lastUpdate) {
    /** @return lo que queda: aportado menos consumido */
    public BigDecimal remainingUsd() {
      return fundedUsd.subtract(consumedUsd);
    }
  }
}

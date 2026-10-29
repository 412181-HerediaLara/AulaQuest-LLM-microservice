package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.IndividualBudgetPort.BulkTopUp;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.IndividualBudgetPort.BulkTopUpResult;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.IndividualBudgetPort.CoursePoolSnapshot;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.IndividualBudgetPort.Credit;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.IndividualBudgetPort.TopUp;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.VerificationIdempotencyPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicAccount;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.BudgetExceededException;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.FundsAmount;
import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Recarga masiva sobre el mismo ledger y dentro de una sola transacción. */
final class BulkCreditTopUps {
  /** Límite temporal para un lote de hasta 500 destinatarios. */
  private static final int BULK_TIMEOUT_SECONDS = 30;
  /** Namespace propio de la operación idempotente. */
  private static final String OPERATION = "consumption.student-top-up.bulk";
  /** Frontera transaccional del lote. */
  private final TransactionTemplate transactions;
  /** Respuesta idempotente durable. */
  private final VerificationIdempotencyPort idempotency;
  /** Serialización de la respuesta durable. */
  private final ObjectMapper mapper;
  /** Estado económico canónico. */
  private final EconomicAccounts accounts;
  /** Lock serializador de la cohorte. */
  private final EconomicSql sql;
  /** Comando de recarga individual reutilizado dentro de la transacción. */
  private final IndividualBudgetCredits credits;

  // Construye la operación sobre los colaboradores del adaptador económico.
  BulkCreditTopUps(PlatformTransactionManager manager, VerificationIdempotencyPort idempotencyParam,
      ObjectMapper mapperParam, EconomicAccounts accountsParam, EconomicSql sqlParam,
      IndividualBudgetCredits creditsParam) {
    transactions = new TransactionTemplate(manager);
    transactions.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    transactions.setTimeout(BULK_TIMEOUT_SECONDS);
    idempotency = idempotencyParam;
    mapper = exactAmounts(mapperParam);
    accounts = accountsParam;
    sql = sqlParam;
    credits = creditsParam;
  }

  // El replay se relee como JsonNode y los decimales volverían como double: la
  // bolsa lleva reservas de 8 decimales y puede superar sus 15 dígitos exactos.
  // Como texto, cada importe se recupera exacto.
  static ObjectMapper exactAmounts(ObjectMapper base) {
    if (base == null) {
      // Sin mapper (adaptador sin idempotencia), topUp rechaza el lote antes de
      // usarlo.
      return base;
    }
    ObjectMapper copy = base.copy();
    copy.configOverride(BigDecimal.class).setFormat(JsonFormat.Value.forShape(JsonFormat.Shape.STRING));
    return copy;
  }

  // Confirma todos los asientos, la auditoría y el replay al mismo tiempo.
  BulkTopUpResult topUp(BulkTopUp bulk) {
    if (TransactionSynchronizationManager.isActualTransactionActive()) {
      throw new IllegalStateException("La recarga masiva exige una frontera transaccional propia");
    }
    if (idempotency == null || mapper == null) {
      throw new IllegalStateException("La recarga masiva requiere idempotencia durable");
    }
    try {
      return transactions.execute(status -> perform(bulk));
    } catch (DuplicateKeyException conflict) {
      throw new EconomicFailure(EconomicFailure.Reason.IDEMPOTENCY_CONFLICT, conflict);
    } catch (DataAccessException | TransactionException unavailable) {
      throw new EconomicFailure(EconomicFailure.Reason.PERSISTENCE_UNAVAILABLE, unavailable);
    }
  }

  private BulkTopUpResult perform(BulkTopUp bulk) {
    sql.lock(bulk.course());
    try {
      var previous = idempotency.replay(OPERATION, bulk.actor(), bulk.key(), hash(bulk));
      if (previous.isPresent()) {
        return mapper.convertValue(previous.get(), BulkTopUpResult.class);
      }
    } catch (CodedException reused) {
      if (CatalogCodes.LLM_IDEMPOTENCY_KEY_REUSED.equals(reused.code())) {
        throw new EconomicFailure(EconomicFailure.Reason.IDEMPOTENCY_CONFLICT, reused);
      }
      throw reused;
    }
    BigDecimal required = bulk.students().stream().map(student -> requiredFor(bulk, student))
        .reduce(BigDecimal.ZERO, BigDecimal::add);
    var courseAccount = new EconomicAccount(EconomicAccount.Kind.COURSE, bulk.course(), null);
    BigDecimal available = accounts.balance(courseAccount).availableUsd();
    if (available.compareTo(required) < 0) {
      throw new BudgetExceededException(available.max(BigDecimal.ZERO));
    }
    // Cada asiento reduce la bolsa exactamente en su requiredFor (la deuda es
    // el
    // mismo committed_usd que descuenta la bolsa), así que este chequeo
    // agregado
    // equivale a los individuales: no se recalcula la cohorte por alumno bajo
    // el lock.
    List<Credit> items = bulk.students().stream().map(student -> credit(bulk, student)).toList();
    var result = new BulkTopUpResult(bulk.key(), bulk.course(), items, pool(bulk.course()));
    idempotency.complete(OPERATION, bulk.actor(), bulk.key(), bulk.key(), mapper.valueToTree(result));
    return result;
  }

  private BigDecimal requiredFor(BulkTopUp bulk, UUID student) {
    var account = new EconomicAccount(EconomicAccount.Kind.STUDENT, bulk.course(), student);
    BigDecimal debt = accounts.balance(account).availableUsd().negate().max(BigDecimal.ZERO);
    return bulk.amountUsd().subtract(debt.min(bulk.amountUsd()));
  }

  private Credit credit(BulkTopUp bulk, UUID student) {
    var childKey = UUID.nameUUIDFromBytes((OPERATION + bulk.actor().serviceId()
        + bulk.actor().delegatedUserId() + bulk.key() + student).getBytes(StandardCharsets.UTF_8));
    var account = new EconomicAccount(EconomicAccount.Kind.STUDENT, bulk.course(), student);
    return credits.topUpWithinCheckedBatch(new TopUp(account, bulk.amountUsd(), bulk.reason(), childKey,
        bulk.actor(), bulk.admin()));
  }

  // Lee el presupuesto y la capacidad bajo el lock económico adquirido.
  CoursePoolSnapshot pool(UUID course) {
    var funding = accounts.coursePool(course);
    var available = accounts.balance(new EconomicAccount(EconomicAccount.Kind.COURSE, course, null)).availableUsd();
    return new CoursePoolSnapshot(funding.total(), funding.allocated(),
        funding.total().subtract(funding.allocated()).subtract(available), available, funding.version(), sql.now());
  }

  private static String hash(BulkTopUp bulk) {
    String canonical = bulk.course() + "|" + bulk.students() + "|"
        + FundsAmount.parse(bulk.amountUsd().toPlainString()).toPlainString() + "|" + bulk.reason();
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException impossible) {
      throw new IllegalStateException("SHA-256 no disponible", impossible);
    }
  }
}

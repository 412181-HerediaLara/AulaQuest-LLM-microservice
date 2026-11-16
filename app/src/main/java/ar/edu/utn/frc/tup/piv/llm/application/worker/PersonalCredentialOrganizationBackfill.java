package ar.edu.utn.frc.tup.piv.llm.application.worker;

import ar.edu.utn.frc.tup.p4.authz.PermissionSource;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PersonalCredentialOrganizationPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Completa la organización de las keys personales que V259 dejó sin ella (sin
 * activaciones): le pregunta a Usuarios (permisos del docente) y, si la
 * respuesta trae su organización, se la asigna. Si no se puede decidir (Usuarios
 * no responde o no informa organización) la key queda sin organización, y no se
 * puede activar hasta que se la asigne. Idempotente: solo toca keys sin
 * organización, y varios workers se reparten las filas con SKIP LOCKED. */
@Component
public class PersonalCredentialOrganizationBackfill {
  /** Registro del job. */
  private static final Logger LOG = LoggerFactory.getLogger(PersonalCredentialOrganizationBackfill.class);

  /** Keys sin organización. */
  private final PersonalCredentialOrganizationPort credentials;
  /** Permisos efectivos del docente, de Usuarios. */
  private final PermissionSource users;
  /** Organización de cada asignación. */
  private final OrganizationScopeContext scope;
  /** Keys por lote. */
  private final int batchSize;
  /** Tope de lotes por corrida. */
  private final int maxBatches;

  /** @param credentialsParam keys sin organización
   * @param usersParam permisos del docente, de Usuarios
   * @param scopeParam organización de cada asignación
   * @param batchSizeParam keys por lote (mínimo 1)
   * @param maxBatchesParam tope de lotes por corrida (mínimo 1) */
  public PersonalCredentialOrganizationBackfill(PersonalCredentialOrganizationPort credentialsParam,
      PermissionSource usersParam, OrganizationScopeContext scopeParam,
      @Value("${llm.personal-key.organization-backfill.batch-size:50}") int batchSizeParam,
      @Value("${llm.personal-key.organization-backfill.max-batches:20}") int maxBatchesParam) {
    this.credentials = credentialsParam;
    this.users = usersParam;
    this.scope = scopeParam;
    this.batchSize = Math.max(1, batchSizeParam);
    this.maxBatches = Math.max(1, maxBatchesParam);
  }

  /** Asigna la organización a las keys que se pueden decidir. Recorre las keys
   * sin organización por lotes con un cursor (creación, id): las que no se
   * pueden decidir no frenan a las que vienen después.
   * @return cuántas keys quedaron con organización en esta corrida */
  @Scheduled(fixedDelayString = "${llm.personal-key.organization-backfill.delay-ms:3600000}",
      initialDelayString = "${llm.personal-key.organization-backfill.initial-delay-ms:120000}")
  @Transactional
  public int run() {
    Map<UUID, Optional<UUID>> organizationOfOwner = new HashMap<>();
    PersonalCredentialOrganizationPort.Unassigned last = null;
    int assigned = 0;
    int seen = 0;
    for (int batch = 0; batch < maxBatches; batch++) {
      List<PersonalCredentialOrganizationPort.Unassigned> pending = credentials.lockUnassigned(batchSize, last);
      for (var key : pending) {
        assigned += assign(key, organizationOfOwner) ? 1 : 0;
      }
      seen += pending.size();
      if (pending.size() < batchSize) {
        break;
      }
      last = pending.get(pending.size() - 1);
    }
    if (seen > 0) {
      LOG.info("Backfill de organización de keys personales: {} asignadas de {} sin organización", assigned, seen);
    }
    return assigned;
  }

  private boolean assign(PersonalCredentialOrganizationPort.Unassigned key,
      Map<UUID, Optional<UUID>> organizationOfOwner) {
    Optional<UUID> organization = organizationOfOwner.computeIfAbsent(key.ownerUserId(), this::organizationOf);
    if (organization.isEmpty()) {
      return false;
    }
    try (var ignored = scope.bindOrganization(organization.get())) {
      return credentials.assign(key.credentialId(), organization.get());
    }
  }

  // Usuarios informa una organización por persona; si no responde o no la
  // informa, no se decide.
  private Optional<UUID> organizationOf(UUID owner) {
    try {
      return Optional.ofNullable(users.load(owner)).map(snapshot -> snapshot.organizationId());
    } catch (RuntimeException unavailable) {
      LOG.warn("Backfill de organización de keys personales: Usuarios no informó la organización del docente {}",
          owner);
      return Optional.empty();
    }
  }
}

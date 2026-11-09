package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.EncryptedSecretService;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.EvaluatorSlotRules;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort.LocalSecret;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort.SecretHandle;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort.VaultSecret;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ModelDescriptor;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** Persistencia de credenciales y deployments neutrales al provider. El
 * comportamiento de los providers pertenece a módulos SPI. */
@Repository
public class ProviderCredentialRepository implements ProviderCredentialPort {
  /** Filas afectadas esperadas de un `update` puntual por id. */
  private static final int EXPECTED_UPDATED_ROWS = 1;
  /** Estado HTTP histórico de la validación del slot (422, no el 400 del catálogo). */
  private static final int HTTP_UNPROCESSABLE = 422;
  /** Bloqueo que ordena altas, activaciones y selecciones de evaluador. */
  private static final String EVALUATOR_LOCK = "llm:evaluator-slots";
  /** Lo que activate y select-for-calibration dejan de usar. */
  private static final String EVALUATOR_IN_USE = "d.evaluator_state='ACTIVE' or d.calibration_target";
  /** Defensa en profundidad del freno: lo que se deja de usar es solo de la
   * organización de la key que entra (parámetro: esa key). */
  private static final String OF_THE_SAME_ORGANIZATION =
      " and credential_id in (select c.id from llm.provider_credentials c"
          + " where c.organization_id is not distinct from"
          + " (select k.organization_id from llm.provider_credentials k where k.id=?))";

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;

  /** Serializa/deserializa configuración y capacidades en JSON. */
  private final ObjectMapper json;

  /** Organization of the request: stamped on new keys and used to list them. */
  private final OrganizationScopeContext organizations;

  /** Without request context: lists and global keys fail closed.
   * @param jdbcParam plantilla JDBC del datasource propio del servicio.
   * @param jsonParam serializador de configuración/capacidades. */
  public ProviderCredentialRepository(JdbcTemplate jdbcParam, ObjectMapper jsonParam) {
    this(jdbcParam, jsonParam, new OrganizationScopeContext());
  }

  /** @param jdbcParam plantilla JDBC del datasource propio del servicio.
   * @param jsonParam serializador de configuración/capacidades.
   * @param organizationsParam organization of the current request */
  @Autowired
  public ProviderCredentialRepository(
      JdbcTemplate jdbcParam, ObjectMapper jsonParam, OrganizationScopeContext organizationsParam) {
    this.jdbc = jdbcParam;
    this.json = jsonParam;
    this.organizations = organizationsParam;
  }

  /** Datos de una credencial nueva a crear, antes de asignarle id/fecha.
   * @param providerKey clave del proveedor
   * @param name nombre visible de la credencial
   * @param configuration configuración pública (no sensible)
   * @param encrypted secretos ya cifrados
   * @param mask máscara mostrable de los secretos */
  public record NewCredential(
      String providerKey,
      String name,
      Map<String, String> configuration,
      EncryptedSecretService.EncryptedSecret encrypted,
      String mask) { }

  /** @param input datos de la credencial a crear.
   * @param actor usuario que crea la credencial.
   * @return la credencial creada. */
  public Credential create(NewCredential input, UUID actor) {
    UUID id = UUID.randomUUID();
    var encrypted = input.encrypted();
    return create(
        new StoredCredential(
            new CredentialIdentity(id, input.providerKey(), input.name()), null, input.configuration(),
            new LocalSecret(encrypted.value(), encrypted.nonce()), input.mask()),
        actor);
  }

  /** Alta con los secretos ya guardados: en el Vault, o cifrados (ADR-027).
   * @param input id reservado, curso, datos y referencia al secreto
   * @param actor usuario que crea la credencial
   * @return la credencial creada */
  @Override
  public Credential create(StoredCredential input, UUID actor) {
    SecretColumns columns = SecretColumns.of(input.secret());
    jdbc.update(
        "insert into"
            + " llm.provider_credentials(id,provider_key,display_name,public_configuration,"
            + "encrypted_secrets,secret_nonce,secret_mask,created_by_user_id,scope,course_cohort_id,"
            + "secret_source,secret_ref,secret_version,owner_user_id,organization_id)"
            + " values(?,?,?,cast(? as jsonb),?,?,?,?,cast(? as llm.provider_credential_scope),?,"
            + "cast(? as llm.provider_secret_source),?,?,?,?)",
        input.id(),
        input.identity().providerKey(),
        input.name(),
        write(input.configuration()),
        columns.encrypted(),
        columns.nonce(),
        input.mask(),
        actor,
        scopeOf(input),
        input.courseCohortId(),
        columns.source(),
        columns.ref(),
        columns.version(),
        input.ownerUserId(),
        organizationOf(input));
    return get(input.id()).orElseThrow();
  }

  // Una key global no tiene curso del que heredar la organización: sin ella no
  // sería de nadie, así que falla antes de escribirse. La de curso la completa
  // el trigger de V196 con la dueña del curso si el contexto no la trae, y si el
  // curso no tiene dueña el CHECK de V218 rechaza la fila: nunca queda una key
  // de curso sin organización.
  private UUID organizationOf(StoredCredential input) {
    return "GLOBAL".equals(scopeOf(input))
        ? organizations.organizationForWrite()
        : organizations.optionalOrganizationFilter().orElse(null);
  }

  /** @return ids de las credenciales que todavía tienen el secreto cifrado en la base */
  public List<UUID> localSecretCredentialIds() {
    return jdbc.queryForList(
        "select id from llm.provider_credentials where secret_source='LOCAL' order by created_at", UUID.class);
  }

  /** Pasa el secreto de una credencial local al Vault y borra el cifrado.
   * @param id credencial a migrar
   * @param vault referencia ya escrita en el Vault
   * @return si se migró (falso si otra instancia ya lo hizo) */
  public boolean moveSecretToVault(UUID id, VaultSecret vault) {
    return jdbc.update(
            "update llm.provider_credentials set secret_source='VAULT',secret_ref=?,secret_version=?,"
                + "encrypted_secrets=null,secret_nonce=null,updated_at=now() where id=? and secret_source='LOCAL'",
            vault.path(),
            vault.version(),
            id)
        == EXPECTED_UPDATED_ROWS;
  }

  /** Lista las credenciales globales de la organización del request,
   * sin exponer sus secretos.
   * @return las credenciales, más recientes primero. */
  public List<CredentialSummary> list() {
    return jdbc.query(
        "select"
            + " id,provider_key,display_name,public_configuration::text,secret_mask,state::text,created_at,rotated_at"
            + " from llm.provider_credentials where scope='GLOBAL' and organization_id=? order by created_at desc",
        (rs, row) ->
            new CredentialSummary(
                new CredentialIdentity(
                    rs.getObject("id", UUID.class), rs.getString("provider_key"), rs.getString("display_name")),
                new CredentialSummaryDetails(
                    map(rs.getString("public_configuration")),
                    rs.getString("secret_mask"),
                    rs.getString("state"),
                    rs.getTimestamp("created_at").toInstant(),
                    instant(rs.getTimestamp("rotated_at")))),
        organizations.organizationFilter());
  }

  /** {@inheritDoc} */
  @Override
  public boolean inRequestOrganization(UUID id) {
    return Boolean.TRUE.equals(jdbc.queryForObject(
        "select exists(select 1 from llm.provider_credentials c"
            + " where c.id=? and c.organization_id=?)",
        Boolean.class, id, organizations.organizationFilter()));
  }

  /** Obtiene una credencial por id, con sus secretos aún cifrados.
   * @param id credencial a buscar.
   * @return la credencial si existe. */
  @Override
  public Optional<Credential> get(UUID id) {
    return jdbc
        .query(
            "select"
                + " id,provider_key,display_name,public_configuration::text,encrypted_secrets,secret_nonce,"
                + "secret_mask,state::text,created_at,secret_ref,secret_version,course_cohort_id,rotated_at,"
                + "owner_user_id,organization_id"
                + " from llm.provider_credentials where id=?",
            (rs, row) -> credentialOf(rs),
            id)
        .stream()
        .findFirst();
  }

  /** Deshabilita una credencial de proveedor activa.
   * @param id credencial a deshabilitar.
   * @throws CodedException si la credencial no está activa (409). */
  @Override
  public void disable(UUID id) {
    if (jdbc.update(
            "update llm.provider_credentials set state='DISABLED',replaced_at=now() where id=? and"
                // Una key ajena se ve como inexistente; la personal no tiene
                // organización y el servicio comprueba que sea de quien llama.
                + " state='ACTIVE' and (scope='USER' or organization_id=?)",
            id, organizations.organizationFilter())
        != EXPECTED_UPDATED_ROWS) {
      throw notActive(id);
    }
  }

  /** @param credentialId credencial activa a usar.
   * @param model modelo a registrar.
   * @param slot tarjeta del candidato (entre el mínimo y el máximo de slot).
   * @return el candidato registrado.
   * @throws CodedException si el slot está fuera de rango (422) o la credencial
   *     no está activa (409). */
  @Transactional
  public Deployment createCandidate(UUID credentialId, ModelDescriptor model, int slot) {
    if (slot < EvaluatorSlotRules.MIN_CANDIDATE_SLOT
        || slot > EvaluatorSlotRules.MAX_CANDIDATE_SLOT) {
      throw CatalogCodes.invalid(
              "El candidato debe ocupar una de las tres tarjetas",
              "slot",
              CatalogCodes.VALIDATION_OUT_OF_RANGE,
              Map.of("min", EvaluatorSlotRules.MIN_CANDIDATE_SLOT,
                     "max", EvaluatorSlotRules.MAX_CANDIDATE_SLOT))
          .withHttpStatus(HTTP_UNPROCESSABLE);
    }
    Credential credential =
        get(credentialId)
            .filter(value -> "ACTIVE".equals(value.state()))
            .orElseThrow(() -> notActive(credentialId));
    // La key personal de un docente nunca es candidata a evaluador de la
    // plataforma.
    if (credential.ownerUserId() != null) {
      throw personalKeyNotCalibrable(credentialId);
    }
    // Límite conocido: los tres slots son globales (índice único de V21) hasta
    // el PR 3 del aislamiento. Si el slot es de otra organización, 409: así
    // el UPDATE de abajo solo archiva un candidato propio.
    requireNotHeldElsewhere(credentialId,
        "d.candidate_slot=? and d.candidate_archived_at is null", slot);
    jdbc.update(
        "update llm.model_deployments set"
            + " candidate_archived_at=now(),candidate_slot=null,calibration_target=false where"
            + " candidate_slot=? and candidate_archived_at is null" + OF_THE_SAME_ORGANIZATION,
        slot, credentialId);
    UUID id = UUID.randomUUID();
    jdbc.update(
        "insert into"
            + " llm.model_deployments(id,credential_id,provider_key,adapter_version,"
            + "model_id,model_version,capabilities,evaluator_state,candidate_slot)"
            + " values(?,?,?,?,?,coalesce(?, 'provider-managed'),cast(? as jsonb),'CANDIDATE',?)",
        id,
        credentialId,
        credential.providerKey(),
        "1",
        model.modelId(),
        model.revision(),
        write(model.capabilities()),
        slot);
    return deployment(id).orElseThrow();
  }

  /** Los modelos candidatos (no archivados) de la organización del request, por
   * slot. El filtro va acá porque de esta lista salen la pantalla del evaluador,
   * los modelos que un curso puede elegir y la validación de {@code deployment_id}
   * en las confirmaciones: así ninguna ofrece ni acepta un modelo ajeno.
   * @return los modelos candidatos, ordenados por slot. */
  public List<Deployment> deployments() {
    return jdbc.query(
        deploymentSql()
            + " where d.candidate_slot is not null and d.candidate_archived_at is null"
            + " and c.organization_id=? order by d.candidate_slot",
        (rs, row) -> deploymentRow(rs),
        organizations.organizationFilter());
  }

  // Hasta el PR 3 hay un solo evaluador, un objetivo y tres slots para todas
  // las organizaciones: ninguna pisa lo que otra usa, 409 sin cambiar nada.
  // Va acá y no en el controller porque la promoción por calibración también
  // activa. El bloqueo dura la transacción del llamador: comprobar y cambiar
  // no se cruzan con otro pedido. Se compara con la organización de la key
  // que entra, porque la promoción llega sin organización en el contexto.
  // El SQL es fijo salvo held, que es una constante de esta clase: la key que
  // entra va siempre como el último parámetro, después de los de held.
  private void requireNotHeldElsewhere(UUID credential, String held, Object... heldArgs) {
    jdbc.query("select pg_advisory_xact_lock(hashtextextended(?, 0))", rs -> { }, EVALUATOR_LOCK);
    Object[] args = java.util.Arrays.copyOf(heldArgs, heldArgs.length + 1);
    args[heldArgs.length] = credential;
    if (Boolean.TRUE.equals(jdbc.queryForObject(
        "select exists(select 1 from llm.model_deployments d"
            + " left join llm.provider_credentials c on c.id=d.credential_id"
            + " where (" + held + ") and c.organization_id is distinct from"
            + " (select k.organization_id from llm.provider_credentials k where k.id=?))",
        Boolean.class, args))) {
      throw new CodedException(CatalogCodes.CONFLICT,
          "Otra organización usa este evaluador, objetivo o tarjeta");
    }
  }

  // Sin modelo, null: el freno compara con una organización nula y responde 409
  // si algo está en uso, como antes; activar o elegir después falla igual.
  private UUID credentialOfDeployment(UUID deployment) {
    return jdbc.queryForList("select credential_id from llm.model_deployments where id=?", UUID.class, deployment)
        .stream().findFirst().orElse(null);
  }

  /** Obtiene un modelo candidato (no archivado) por id.
   * @param id modelo a buscar.
   * @return el modelo si existe y no está archivado. */
  public Optional<Deployment> deployment(UUID id) {
    return jdbc
        .query(
            deploymentSql() + " where d.id=? and d.candidate_archived_at is null",
            (rs, row) -> deploymentRow(rs),
            id)
        .stream()
        .findFirst();
  }

  /** Obtiene el modelo actualmente activo como evaluador. Sin ninguno en
   * {@code evaluator_state='ACTIVE'}, devuelve el que asigna
   * {@code function_model_config.evaluator}, que es el que el Gateway invoca.
   * @return el modelo activo, si hay alguno. */
  public Optional<Deployment> active() {
    return jdbc
        .query(
            deploymentSql() + " where d.evaluator_state='ACTIVE'", (rs, row) -> deploymentRow(rs))
        .stream()
        .findFirst()
        .or(() -> jdbc
            .query(
                deploymentSql() + " join llm.function_model_config f on f.model_deployment_id=d.id"
                    + " where f.organization_id=? and f.function='evaluator' and f.enabled",
                (rs, row) -> deploymentRow(rs), organizations.organizationFilter())
            .stream()
            .findFirst());
  }

  /** El evaluador en uso, solo si se puede calibrar: un candidato vigente de
   * la organización. El de {@code function_model_config} sin lugar de
   * candidato (p. ej. el sembrado de prueba) no sirve de modelo por defecto.
   * @return el evaluador en uso calibrable, si hay */
  public Optional<Deployment> activeCandidate() {
    return activeCandidate(null);
  }

  /** Como {@link #activeCandidate()}; sin organización en el contexto (worker)
   * toma la del curso, para no elegir el evaluador de otra organización.
   * @param courseId curso del que se toma la organización, o null
   * @return el evaluador en uso calibrable, si hay */
  public Optional<Deployment> activeCandidate(UUID courseId) {
    // El ACTIVE de otra organización no tapa el de esta;
    // sin organización, toda la plataforma.
    UUID organization = organizations.optionalOrganizationFilter().orElseGet(() -> organizationOf(courseId));
    String ofOrganization = organization == null
        ? " where d.candidate_slot is not null and d.candidate_archived_at is null"
        : " where d.candidate_slot is not null and d.candidate_archived_at is null"
            + " and c.organization_id=?";
    return deploymentsOf(
            deploymentSql() + ofOrganization + " and d.evaluator_state='ACTIVE' order by d.candidate_slot",
            organization)
        .stream()
        .findFirst()
        .or(() -> deploymentsOf(
                deploymentSql() + " join llm.function_model_config f on f.model_deployment_id=d.id"
                    + " and f.organization_id=c.organization_id"
                    + ofOrganization + " and f.function='evaluator' and f.enabled order by d.candidate_slot",
                organization)
            .stream()
            .findFirst());
  }

  private UUID organizationOf(UUID courseId) {
    if (courseId == null) {
      return null;
    }
    return jdbc.queryForList("select organization_id from llm.course_organizations where course_id = ?",
        UUID.class, courseId).stream().findFirst().orElse(null);
  }

  private List<Deployment> deploymentsOf(String sql, UUID organization) {
    return organization == null
        ? jdbc.query(sql, (rs, row) -> deploymentRow(rs))
        : jdbc.query(sql, (rs, row) -> deploymentRow(rs), organization);
  }

  /** Obtiene el modelo actualmente seleccionado como objetivo de calibración.
   * @return el modelo objetivo, si hay alguno. */
  public Optional<Deployment> calibrationTarget() {
    return jdbc
        .query(
            deploymentSql()
                + " where d.calibration_target=true and d.candidate_archived_at is null",
            (rs, row) -> deploymentRow(rs))
        .stream()
        .findFirst();
  }

  /** Alias de {@link #deployment(UUID)}, usado desde el puerto de invocación de
   * modelos.
   * @param id modelo a buscar.
   * @return el modelo si existe y no está archivado. */
  public Optional<Deployment> forId(UUID id) {
    return deployment(id);
  }

  /** @param id identificador del deployment
   * @return deployment sin considerar el archivado de calibración para el runtime
   *     TUTOR */
  public Optional<Deployment> runtimeDeployment(UUID id) {
    return jdbc.query(deploymentSql() + " where d.id=?", (rs, row) -> deploymentRow(rs), id)
        .stream().findFirst();
  }

  /** Selecciona un modelo candidato como el único objetivo de calibración.
   * @param id modelo candidato a seleccionar.
   * @throws CodedException si el candidato no existe o está deshabilitado (409) */
  // En una transacción: si el candidato nuevo se rechaza, el anterior sigue
  // elegido.
  @Transactional
  public void selectForCalibration(UUID id) {
    // Lo mismo que activate: la calibración aprobada promueve este objetivo.
    UUID credential = credentialOfDeployment(id);
    requireNotHeldElsewhere(credential, EVALUATOR_IN_USE);
    jdbc.update(
        "update llm.model_deployments set calibration_target=false where calibration_target"
            + OF_THE_SAME_ORGANIZATION, credential);
    // Solo un candidato con tarjeta y sin archivar: es lo que exige activate(),
    // así una corrida aprobada siempre puede promoverlo.
    if (jdbc.update(
            "update llm.model_deployments set calibration_target=true where id=? and"
                + " evaluator_state <> 'DISABLED' and candidate_slot is not null"
                + " and candidate_archived_at is null",
            id)
        != EXPECTED_UPDATED_ROWS) {
      throw candidateNotFound(id,
          "El modelo candidato no existe o está deshabilitado, o no ocupa una tarjeta de candidato");
    }
  }

  /** T-658: una corrida institucional fallida vuelve a dejar el deployment
   * del target global.
   * @param id modelo candidato a excluir del objetivo de calibración. */
  public void excludeFromCalibrationTarget(UUID id) {
    jdbc.update(
        "update llm.model_deployments set calibration_target=false where id=? and"
            + " candidate_archived_at is null",
        id);
  }

  /** Activa un modelo candidato como el evaluador vigente, desactivando el
   * anterior.
   * @param id modelo candidato a activar.
   * @throws CodedException si el candidato no cumple los requisitos (409) o el
   *     evaluador u objetivo vigente es de otra organización (409) */
  // En una transacción para que el bloqueo cubra la comprobación y los dos
  // UPDATE, también cuando la llama la promoción por calibración.
  @Transactional
  public void activate(UUID id) {
    // Límite conocido: hay un solo evaluador vigente para toda la plataforma
    // hasta el PR 3 del aislamiento; si el vigente o el objetivo son de otra
    // organización, no se reemplazan.
    UUID credential = credentialOfDeployment(id);
    requireNotHeldElsewhere(credential, EVALUATOR_IN_USE);
    jdbc.update(
        "update llm.model_deployments set evaluator_state='CANDIDATE',calibration_target=false"
            + " where (evaluator_state='ACTIVE' or calibration_target)" + OF_THE_SAME_ORGANIZATION,
        credential);
    if (jdbc.update(
            "update llm.model_deployments set evaluator_state='ACTIVE',calibration_target=true"
                + " where id=? and evaluator_state='CANDIDATE' and candidate_slot is not null and"
                + " candidate_archived_at is null and chat_verified_at is not null",
            id)
        != EXPECTED_UPDATED_ROWS) {
      throw new CodedException(
          CatalogCodes.LLM_CANDIDATE_NOT_ACTIVATABLE,
          "El candidato debe responder correctamente en el chat antes de activarse",
          Map.of("deploymentId", id));
    }
  }

  /** Marca un modelo candidato como verificado por chat, requisito para poder
   * activarlo.
   * @param id modelo candidato a marcar. */
  public void markChatVerified(UUID id) {
    jdbc.update(
        "update llm.model_deployments set chat_verified_at=now() where id=? and"
            + " candidate_archived_at is null",
        id);
  }

  /** Una calibración institucional aprobada cuenta como verificación del chat:
   * marca la fecha solo si faltaba.
   * @param id modelo candidato que pasó la calibración. */
  public void markVerifiedByCalibration(UUID id) {
    if (isPersonalKeyDeployment(id)) {
      throw personalKeyNotCalibrable(id);
    }
    jdbc.update(
        "update llm.model_deployments set chat_verified_at=coalesce(chat_verified_at,now())"
            + " where id=? and candidate_archived_at is null",
        id);
  }

  /** @param id modelo
   * @return si es de la key personal de un docente ("Mis keys") */
  public boolean isPersonalKeyDeployment(UUID id) {
    return Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from llm.model_deployments d"
        + " join llm.provider_credentials c on c.id=d.credential_id where d.id=? and c.owner_user_id is not null)",
        Boolean.class, id));
  }

  private static CodedException personalKeyNotCalibrable(UUID id) {
    return new CodedException(CatalogCodes.LLM_DEPLOYMENT_FOREIGN_SCOPE,
        "La key personal de un docente no se calibra ni es evaluador de la plataforma", Map.of("id", id));
  }

  /** Archiva un modelo candidato, liberando su slot y desactivándolo si estaba
   * activo.
   * @param id modelo candidato a archivar.
   * @throws CodedException si el candidato no existe (409). */
  @Override
  public void archiveCandidate(UUID id) {
    if (jdbc.update(
            "update llm.model_deployments set"
                + " candidate_archived_at=now(),candidate_slot=null,calibration_target=false,evaluator_state=case"
                + " when evaluator_state='ACTIVE' then 'CANDIDATE'::llm.evaluator_deployment_state"
                + " else evaluator_state end where id=? and candidate_archived_at is null",
            id)
        != EXPECTED_UPDATED_ROWS) {
      throw candidateNotFound(id, "El candidato no existe");
    }
  }

  /** Registra el consumo de tokens de una llamada a un modelo desplegado.
   * @param deploymentId modelo desplegado que se usó.
   * @param kind tipo de uso (p. ej. "ADMIN_TEST", "EVALUATION").
   * @param input tokens de entrada consumidos.
   * @param output tokens de salida consumidos. */
  public void recordUsage(UUID deploymentId, String kind, int input, int output) {
    jdbc.update(
        "insert into"
            + " llm.llm_usage_records(model_deployment_id,usage_kind,input_tokens,output_tokens)"
            + " values(?,cast(? as llm.llm_usage_kind),?,?)",
        deploymentId,
        kind,
        input,
        output);
  }

  /** Consulta el consumo de tokens acumulado de un modelo desplegado.
   * @param id modelo desplegado a consultar.
   * @return el consumo acumulado; ceros si no tiene registros. */
  public Usage usage(UUID id) {
    return jdbc
        .query(
            "select coalesce(sum(input_tokens),0) as input_tokens,"
                + "coalesce(sum(output_tokens),0) as output_tokens,count(*)"
                + " filter(where usage_kind='ADMIN_TEST') as admin_test_count,count(*) filter(where"
                + " usage_kind='EVALUATION') as evaluation_count from llm.llm_usage_records where"
                + " model_deployment_id=?",
            (rs, row) ->
                new Usage(
                    rs.getLong("input_tokens"),
                    rs.getLong("output_tokens"),
                    rs.getLong("admin_test_count"),
                    rs.getLong("evaluation_count")),
            id)
        .stream()
        .findFirst()
        .orElse(new Usage(0, 0, 0, 0));
  }

  private String deploymentSql() {
    return "select"
        + " d.id,d.credential_id,d.provider_key,c.display_name,d.model_id,d.evaluator_state::text,"
        + "d.created_at,d.candidate_slot,d.chat_verified_at,d.capabilities::text"
        + " from llm.model_deployments d join llm.provider_credentials c on"
        + " c.id=d.credential_id";
  }

  private Deployment deploymentRow(ResultSet rs) throws SQLException {
    return new Deployment(
        new DeploymentIdentity(
            rs.getObject("id", UUID.class),
            rs.getObject("credential_id", UUID.class),
            rs.getString("provider_key"),
            rs.getString("display_name"),
            rs.getString("model_id")),
        new DeploymentStatus(
            rs.getString("evaluator_state"),
            rs.getTimestamp("created_at").toInstant(),
            rs.getObject("candidate_slot", Integer.class),
            rs.getTimestamp("chat_verified_at") == null
                ? null
                : rs.getTimestamp("chat_verified_at").toInstant(),
            map(rs.getString("capabilities"))));
  }

  private Map<String, String> map(String value) {
    try {
      return json.readValue(value, new TypeReference<>() { });
    } catch (Exception exception) {
      throw new IllegalStateException("Configuración de proveedor inválida", exception);
    }
  }

  private static Instant instant(java.sql.Timestamp value) {
    return value == null ? null : value.toInstant();
  }

  private Credential credentialOf(ResultSet rs) throws SQLException {
    var rotatedAt = rs.getTimestamp("rotated_at");
    return new Credential(
        new CredentialIdentity(
            rs.getObject("id", UUID.class), rs.getString("provider_key"), rs.getString("display_name"),
            rs.getObject("organization_id", UUID.class)),
        new CredentialSecrets(
            rs.getBytes("encrypted_secrets"),
            rs.getBytes("secret_nonce"),
            rs.getString("secret_mask"),
            rs.getString("secret_ref"),
            rs.getObject("secret_version", Integer.class)),
        new CredentialStatus(
            map(rs.getString("public_configuration")),
            rs.getString("state"),
            rs.getTimestamp("created_at").toInstant(),
            rs.getObject("course_cohort_id", UUID.class),
            rotatedAt == null ? null : rotatedAt.toInstant(),
            rs.getObject("owner_user_id", UUID.class)));
  }

  // HU 10110: una key con dueño es "Mis keys" (USER); si no, del curso o
  // global.
  private static String scopeOf(StoredCredential input) {
    if (input.ownerUserId() != null) {
      return "USER";
    }
    return input.courseCohortId() == null ? "GLOBAL" : "COURSE";
  }

  private String write(Object value) {
    try {
      return json.writeValueAsString(value);
    } catch (Exception exception) {
      throw new IllegalStateException("No se pudo serializar la configuración", exception);
    }
  }

  /** Columnas de la fila según dónde está el secreto.
   * @param encrypted secretos cifrados, solo si es local
   * @param nonce nonce del cifrado, solo si es local
   * @param source {@code LOCAL} o {@code VAULT}
   * @param ref ruta en el Vault, solo si es del Vault
   * @param version versión en el Vault, solo si es del Vault */
  private record SecretColumns(byte[] encrypted, byte[] nonce, String source, String ref, Integer version) {
    static SecretColumns of(SecretHandle handle) {
      return switch (handle) {
        case LocalSecret local -> new SecretColumns(local.encryptedSecrets(), local.nonce(), "LOCAL", null, null);
        case VaultSecret vault -> new SecretColumns(null, null, "VAULT", vault.path(), vault.version());
      };
    }
  }

  /** @param configuration configuración pública (no sensible)
   * @param mask máscara mostrable de los secretos
   * @param state estado de la credencial
   * @param createdAt fecha de creación
   * @param rotatedAt última rotación, o {@code null} */
  public record CredentialSummaryDetails(
      Map<String, String> configuration, String mask, String state, Instant createdAt, Instant rotatedAt) {
    /** Sin rotaciones.
     * @param configurationParam configuración pública
     * @param maskParam máscara
     * @param stateParam estado
     * @param createdAtParam fecha de creación */
    public CredentialSummaryDetails(
        Map<String, String> configurationParam, String maskParam, String stateParam, Instant createdAtParam) {
      this(configurationParam, maskParam, stateParam, createdAtParam, null);
    }
  }

  /** Resumen de una credencial, sin exponer sus secretos.
   * @param identity id, proveedor y nombre visible
   * @param details configuración, máscara, estado y fecha de creación */
  public record CredentialSummary(
      @JsonUnwrapped CredentialIdentity identity,
      @JsonUnwrapped CredentialSummaryDetails details) {
    /** @return id de la credencial */
    public UUID id() {
      return identity.id();
    }

    /** @return clave del proveedor */
    public String providerKey() {
      return identity.providerKey();
    }

    /** @return nombre visible de la credencial */
    public String displayName() {
      return identity.displayName();
    }

    /** @return configuración pública (no sensible) */
    public Map<String, String> configuration() {
      return details.configuration();
    }

    /** @return máscara mostrable de los secretos */
    public String mask() {
      return details.mask();
    }

    /** @return estado de la credencial */
    public String state() {
      return details.state();
    }

    /** @return fecha de creación */
    public Instant createdAt() {
      return details.createdAt();
    }

    /** @return última rotación de la key, o {@code null} */
    public Instant rotatedAt() {
      return details.rotatedAt();
    }
  }

  /** @param id id del modelo desplegado
   * @param credentialId credencial de la que depende
   * @param providerKey clave del proveedor
   * @param credentialName nombre visible de la credencial
   * @param modelId id del modelo en el proveedor */
  public record DeploymentIdentity(
      UUID id, UUID credentialId, String providerKey, String credentialName, String modelId) { }

  /** @param state estado del modelo (candidato/activo/etc.)
   * @param createdAt fecha de creación
   * @param candidateSlot slot de candidato, o {@code null} si archivado
   * @param chatVerifiedAt fecha de verificación por chat, o {@code null}
   * @param capabilities capacidades del modelo */
  public record DeploymentStatus(
      String state, Instant createdAt, Integer candidateSlot, Instant chatVerifiedAt, Map<String, String> capabilities) { }

  /** Modelo desplegado bajo una credencial, con su estado.
   * @param identity id, credencial, proveedor, nombre y modelo
   * @param status estado, fechas, slot de candidato y capacidades */
  public record Deployment(
      @JsonUnwrapped DeploymentIdentity identity, @JsonUnwrapped DeploymentStatus status) {
    /** @return id del modelo desplegado */
    public UUID id() {
      return identity.id();
    }

    /** @return credencial de la que depende */
    public UUID credentialId() {
      return identity.credentialId();
    }

    /** @return clave del proveedor */
    public String providerKey() {
      return identity.providerKey();
    }

    /** @return nombre visible de la credencial */
    public String credentialName() {
      return identity.credentialName();
    }

    /** @return id del modelo en el proveedor */
    public String modelId() {
      return identity.modelId();
    }

    /** @return estado del modelo (candidato/activo/etc.) */
    public String state() {
      return status.state();
    }

    /** @return fecha de creación */
    public Instant createdAt() {
      return status.createdAt();
    }

    /** @return slot de candidato, o {@code null} si archivado */
    public Integer candidateSlot() {
      return status.candidateSlot();
    }

    /** @return fecha de verificación por chat, o {@code null} */
    public Instant chatVerifiedAt() {
      return status.chatVerifiedAt();
    }

    /** @return capacidades del modelo */
    public Map<String, String> capabilities() {
      return status.capabilities();
    }
  }

  private static CodedException candidateNotFound(UUID id, String detail) {
    return new CodedException(
        CatalogCodes.LLM_CANDIDATE_NOT_FOUND, detail, Map.of("deploymentId", id));
  }

  private static CodedException notActive(UUID id) {
    return new CodedException(
        CatalogCodes.LLM_CREDENTIAL_NOT_ACTIVE,
        "La credencial no está activa",
        Map.of("credentialId", id));
  }

  /** @param inputTokens tokens de entrada consumidos.
   * @param outputTokens tokens de salida consumidos.
   * @param adminTests cantidad de llamadas de prueba de administración.
   * @param evaluations cantidad de llamadas de evaluación. */
  public record Usage(long inputTokens, long outputTokens, long adminTests, long evaluations) { }
}

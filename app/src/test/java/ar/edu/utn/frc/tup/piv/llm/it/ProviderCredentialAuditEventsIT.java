package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialAuditOutboxAdapter;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.ProviderAdminFact;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderAdminEventPort;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Issue 511 de punta a punta contra Postgres real, con la publicación encendida: las seis operaciones
 * sobre una credencial de proveedor dejan su fila de auditoría y un evento {@code PROVIDER_CREDENTIAL_*}
 * por hecho; lo rechazado, lo que no cambia nada y la repetición de un pedido no dejan nada.
 * Transaccional para no dejar credenciales ni eventos a los demás ITs. */
@Transactional
@TestPropertySource(properties = "llm.credentials.audit-events.enabled=true")
class ProviderCredentialAuditEventsIT extends AbstractIntegrationIT {
  private static final String BASE = "/api/llm/admin";
  private static final String FUNDS = "/api/llm/admin/consumption/credentials";
  private static final UUID ADMIN = UUID.randomUUID();

  @Autowired
  private ProviderAdminEventPort events;

  private static MockHttpServletRequestBuilder admin(MockHttpServletRequestBuilder request) {
    return request
        .header("X-Principal-Type", "user")
        .header("X-User-Id", ADMIN.toString())
        .header("X-User-Roles", "ADMIN")
        .header("X-Request-Id", "req-it-511")
        .contentType(MediaType.APPLICATION_JSON);
  }

  private static MockHttpServletRequestBuilder backoffice(MockHttpServletRequestBuilder request, String key) {
    return request
        .header("X-Principal-Type", "service")
        .header("X-Service-Id", "backoffice-service")
        .header("X-Service-Scopes", "llm.golden-set.manage llm.consumption.read llm.consumption.write")
        .header("X-Delegated-User", ADMIN.toString())
        .header("X-Actor-Id", ADMIN.toString())
        .header("X-User-Roles", "ADMIN")
        .header("Idempotency-Key", key)
        .contentType(MediaType.APPLICATION_JSON);
  }

  private static String unique(String name) {
    return name + " " + UUID.randomUUID();
  }

  private UUID create(String name) throws Exception {
    String body = mvc.perform(admin(post(BASE + "/provider-credentials")).content(
            "{\"provider_key\":\"fake\",\"display_name\":\"" + name + "\",\"configuration\":{},"
                + "\"secrets\":{\"apiKey\":\"gsk_abcdefghij1234a91F\"}}"))
        .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    return UUID.fromString(json.readTree(body).get("id").asText());
  }

  private List<Map<String, Object>> queued(UUID credential) {
    return jdbc.queryForList("select event_type, topic, producer, organization_id, payload::text payload"
        + " from llm.event_outbox where message_key = ? and event_type like 'PROVIDER_CREDENTIAL_%'",
        credential.toString());
  }

  private List<String> types(UUID credential) {
    return queued(credential).stream().map(row -> (String) row.get("event_type")).toList();
  }

  private List<String> audited(UUID credential) {
    return jdbc.queryForList("select action from llm.audit_events where resource_type = 'provider-credential'"
        + " and resource_id = ?", String.class, credential);
  }

  @Test
  void everyConfirmedOperationLeavesOneAuditRowAndOneEvent() throws Exception {
    String name = unique("Fake auditada");
    UUID id = create(name);
    UUID other = create(unique("Fake vecina"));
    UUID organization = jdbc.queryForObject(
        "select organization_id from llm.provider_credentials where id = ?", UUID.class, id);
    assertThat(organization).as("una key de la organización tiene dueña").isNotNull();
    assertThat(types(id)).containsExactly("PROVIDER_CREDENTIAL_CREATED");

    String renamed = unique("Fake renombrada");
    mvc.perform(admin(patch(BASE + "/provider-credentials/" + id)).content("{\"display_name\":\"" + renamed + "\"}"))
        .andExpect(status().isOk());
    // Editar sin cambiar nada responde 200 con lo mismo y no cuenta como modificación.
    mvc.perform(admin(patch(BASE + "/provider-credentials/" + id)).content("{\"display_name\":\"" + renamed + "\"}"))
        .andExpect(status().isOk());
    mvc.perform(admin(patch(BASE + "/provider-credentials/" + id)).content("{}")).andExpect(status().isOk());
    mvc.perform(admin(put(BASE + "/provider-credentials/" + id + "/secret")).content("{\"secrets\":{}}"))
        .andExpect(status().isOk());

    String topUp = UUID.randomUUID().toString();
    for (int replay = 0; replay < 2; replay++) {
      mvc.perform(backoffice(post(FUNDS + "/" + id + "/funds/top-ups"), topUp)
              .content("{\"amount_usd\":\"15\",\"reason\":\"recarga IT\"}"))
          .andExpect(status().is2xxSuccessful());
    }
    // Una corrección con el mismo importe, pedida dos veces, son dos hechos.
    for (int time = 0; time < 2; time++) {
      mvc.perform(backoffice(put(FUNDS + "/" + id + "/funds"), UUID.randomUUID().toString())
              .content("{\"amount_usd\":\"40\",\"reason\":\"ajuste IT\"}"))
          .andExpect(status().isOk());
    }
    mvc.perform(admin(delete(BASE + "/provider-credentials/" + id))).andExpect(status().isOk());

    assertThat(types(id)).containsExactlyInAnyOrder(
        "PROVIDER_CREDENTIAL_CREATED", "PROVIDER_CREDENTIAL_UPDATED", "PROVIDER_CREDENTIAL_SECRET_ROTATED",
        "PROVIDER_CREDENTIAL_FUNDS_TOPPED_UP", "PROVIDER_CREDENTIAL_FUNDS_SET", "PROVIDER_CREDENTIAL_FUNDS_SET",
        "PROVIDER_CREDENTIAL_DISABLED");
    assertThat(audited(id)).containsExactlyInAnyOrder("provider-credential.created", "provider-credential.updated",
        "provider-credential.secret-rotated", "provider-credential.disabled");
    assertThat(jdbc.queryForObject("select count(*) from llm.audit_events where action like"
        + " 'consumption.credential-funds.%' and details->>'credential_id' = ?", Integer.class, id.toString()))
        .as("los saldos conservan su auditoría de siempre").isEqualTo(3);
    assertThat(jdbc.queryForObject("select count(*) from llm.audit_events where resource_type ="
        + " 'provider-credential' and resource_id = ? and actor_user_id = ? and organization_id = ?"
        + " and request_id = 'req-it-511'", Integer.class, id, ADMIN, organization)).isEqualTo(4);
    assertThat(types(other)).as("la otra credencial solo se creó").containsExactly("PROVIDER_CREDENTIAL_CREATED");

    for (Map<String, Object> row : queued(id)) {
      assertThat(row).containsEntry("topic", "llm.events").containsEntry("producer", "tema-07-llm-service")
          .containsEntry("organization_id", organization);
      JsonNode payload = json.readTree((String) row.get("payload"));
      assertThat(payload.get("credential_id").asText()).isEqualTo(id.toString());
      assertThat(payload.get("actor").get("user_id").asText()).isEqualTo(ADMIN.toString());
      assertThat(payload.get("entity").get("scope").asText()).isEqualTo("GLOBAL");
      assertThat(payload.toString()).doesNotContain("gsk_").doesNotContain("a91F").doesNotContain("secret");
    }
    JsonNode edit = payloadOf(id, "PROVIDER_CREDENTIAL_UPDATED");
    assertThat(edit.get("changes").get("display_name").get("before").asText()).isEqualTo(name);
    assertThat(edit.get("changes").get("display_name").get("after").asText()).isEqualTo(renamed);
    assertThat(edit.get("entity").get("display_name").asText()).isEqualTo(renamed);
    JsonNode recharge = payloadOf(id, "PROVIDER_CREDENTIAL_FUNDS_TOPPED_UP");
    assertThat(recharge.get("funds").get("movement").asText()).isEqualTo("TOP_UP");
    assertThat(recharge.get("funds").get("amount_usd").asText()).isEqualTo("15.0000");
    assertThat(recharge.get("funds").get("funded_usd_after").asText()).isEqualTo("15.0000");
    assertThat(recharge.get("reason").asText()).isEqualTo("recarga IT");
    assertThat(recharge.get("actor").get("via_service").asText()).isEqualTo("backoffice-service");
  }

  @Test
  void aRejectedOperationLeavesNeitherAuditRowNorEvent() throws Exception {
    String taken = unique("Fake ocupada");
    create(taken);
    UUID id = create(unique("Fake rechazada"));

    mvc.perform(admin(patch(BASE + "/provider-credentials/" + id)).content("{\"display_name\":\"" + taken + "\"}"))
        .andExpect(status().isConflict());
    mvc.perform(admin(post(BASE + "/provider-credentials")).content(
            "{\"provider_key\":\"fake\",\"display_name\":\"" + taken + "\",\"configuration\":{},\"secrets\":{}}"))
        .andExpect(status().isConflict());
    mvc.perform(admin(delete(BASE + "/provider-credentials/" + UUID.randomUUID()))).andExpect(status().isNotFound());

    assertThat(types(id)).containsExactly("PROVIDER_CREDENTIAL_CREATED");
    assertThat(audited(id)).containsExactly("provider-credential.created");
    assertThat(jdbc.queryForObject("select count(*) from llm.audit_events a join llm.provider_credentials c"
        + " on c.id = a.resource_id where a.resource_type = 'provider-credential' and c.display_name = ?",
        Integer.class, taken)).as("el alta repetida no dejó una segunda fila").isEqualTo(1);
  }

  @Test
  void aPersonalKeyIsAuditedButNotPublished() throws Exception {
    String body = mvc.perform(post("/api/llm/me/provider-credentials")
            .header("X-Principal-Type", "user").header("X-User-Id", TEACHER.toString())
            .header("X-User-Roles", "PROFESSOR").contentType(MediaType.APPLICATION_JSON)
            .content("{\"provider_key\":\"fake\",\"display_name\":\"" + unique("Mi key") + "\",\"configuration\":{},"
                + "\"secrets\":{}}"))
        .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    UUID mine = UUID.fromString(json.readTree(body).get("id").asText());

    assertThat(audited(mine)).containsExactly("provider-credential.created");
    assertThat(jdbc.queryForObject("select actor_user_id from llm.audit_events where resource_id = ?", UUID.class,
        mine)).isEqualTo(TEACHER);
    assertThat(queued(mine)).isEmpty();
  }

  @Test
  @Transactional(propagation = Propagation.NOT_SUPPORTED)
  void theEventCanOnlyBeQueuedInsideTheTransactionOfTheChange() {
    var fact = new ProviderAdminFact(UUID.randomUUID(), ProviderAdminFact.Action.CREATED,
        new ProviderAdminFact.Subject(UUID.randomUUID(), "Sin transacción", "fake", "GLOBAL", null,
            UUID.randomUUID()),
        CallerIdentity.ofUser(ADMIN, "req-it-511", null), Instant.now(), null, null);

    assertThat(events).isInstanceOf(ProviderCredentialAuditOutboxAdapter.class);
    assertThatThrownBy(() -> events.publish(fact)).isInstanceOf(IllegalTransactionStateException.class);
    assertThat(jdbc.queryForObject("select count(*) from llm.event_outbox where event_id = ?", Integer.class,
        fact.eventId())).isZero();
  }

  private JsonNode payloadOf(UUID credential, String type) throws Exception {
    List<Map<String, Object>> rows = queued(credential).stream().filter(row -> type.equals(row.get("event_type")))
        .toList();
    assertThat(rows).hasSize(1);
    return json.readTree((String) rows.get(0).get("payload"));
  }
}

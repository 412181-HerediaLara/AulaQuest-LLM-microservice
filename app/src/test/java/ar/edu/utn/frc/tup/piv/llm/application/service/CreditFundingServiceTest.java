package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CreditProvenancePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FundingAdministrationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FundingApprovalPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FundingBackingPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FundingRequestPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import java.math.BigDecimal;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CreditFundingServiceTest {
  @Test
  void onlyActualOwnerCanRequestBackingAndUnknownKeysDoNotRevealOwnership() {
    var requests = mock(FundingRequestPort.class);
    var credentials = mock(ProviderCredentialPort.class);
    var service = new CreditFundingService(mock(FundingAdministrationPort.class), requests,
        mock(FundingApprovalPort.class), mock(FundingBackingPort.class), credentials);
    var context = new FundingRequestPort.Context(new CreditProvenancePort.Checkpoint(
        new CreditProvenancePort.Scope(UUID.randomUUID(), UUID.randomUUID()), "economic-evidence", "request",
        "00-11111111111111111111111111111111-1111111111111111-01"), UUID.randomUUID(), UUID.randomUUID());
    UUID key = UUID.randomUUID();
    when(credentials.get(key)).thenReturn(Optional.empty());
    assertThatThrownBy(() -> service.request(context, key, BigDecimal.ONE)).isInstanceOf(NoSuchElementException.class);
    var metadata = mock(ProviderCredentialPort.Credential.class);
    when(metadata.ownerUserId()).thenReturn(UUID.randomUUID());
    when(credentials.get(key)).thenReturn(Optional.of(metadata));
    assertThatThrownBy(() -> service.request(context, key, BigDecimal.ONE)).isInstanceOf(NoSuchElementException.class);
    verifyNoInteractions(requests);
    when(metadata.ownerUserId()).thenReturn(context.actor());
    when(metadata.scopeName()).thenReturn("STUDENT");
    assertThatThrownBy(() -> service.request(context, key, BigDecimal.ONE)).isInstanceOf(NoSuchElementException.class);
    verifyNoInteractions(requests);
    when(metadata.scopeName()).thenReturn("USER");
    UUID pending = UUID.randomUUID();
    when(requests.requestOwned(any(), any(), any())).thenReturn(pending);
    assertThat(service.request(context, key, BigDecimal.ONE)).isEqualTo(pending);
  }
}

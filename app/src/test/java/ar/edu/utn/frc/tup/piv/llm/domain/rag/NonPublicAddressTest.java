package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;
import org.junit.jupiter.api.Test;

/** Clasificación de direcciones no públicas que complementa a {@link InetAddress}. */
class NonPublicAddressTest {

  @Test
  void aPublicIpv6AddressIsNotNonPublic() throws Exception {
    assertThat(NonPublicAddress.matches(InetAddress.getByName("2001:db8::1"))).isFalse();
  }

  @Test
  void aPublicIpv4AddressIsNotNonPublic() throws Exception {
    assertThat(NonPublicAddress.matches(InetAddress.getByName("8.8.8.8"))).isFalse();
  }

  @Test
  void aReservedIpv4PrefixThatIsNotSiteLocalIsNonPublic() throws Exception {
    assertThat(NonPublicAddress.matches(InetAddress.getByName("198.18.0.1"))).isTrue();
  }
}

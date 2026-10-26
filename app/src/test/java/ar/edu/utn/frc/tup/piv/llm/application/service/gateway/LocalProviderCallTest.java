package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderKeys;
import org.junit.jupiter.api.Test;

class LocalProviderCallTest {

  @Test
  void onlyTheExactInProcessProviderIsMarkedAndTheMarkIsRestored() {
    assertFalse(LocalProviderCall.active());
    assertEquals("ok", LocalProviderCall.with(ProviderKeys.ONNX_LOCAL, () -> {
      assertTrue(LocalProviderCall.active());
      return "ok";
    }));
    assertFalse(LocalProviderCall.active());
  }

  @Test
  void externalProvidersAreNotMarked() {
    for (String provider : new String[] {"openai", "onnx", "onnx-local-2", null}) {
      LocalProviderCall.with(provider, () -> {
        assertFalse(LocalProviderCall.active());
        return null;
      });
    }
  }

  @Test
  void theInProcessProviderIsMarkedWhateverItsCaseOrSpacing() {
    for (String provider : new String[] {
        "onnx-local", "ONNX-LOCAL", "Onnx-Local", " onnx-local "}) {
      LocalProviderCall.with(provider, () -> {
        assertTrue(LocalProviderCall.active(), "no se marcó " + provider);
        return null;
      });
      assertFalse(LocalProviderCall.active());
    }
  }

  @Test
  void theMarkIsRestoredWhenTheBodyFailsAndNestedCallsKeepIt() {
    assertThrows(IllegalStateException.class, () -> LocalProviderCall.with(ProviderKeys.ONNX_LOCAL, () -> {
      throw new IllegalStateException("synthetic");
    }));
    assertFalse(LocalProviderCall.active());
    LocalProviderCall.with(ProviderKeys.ONNX_LOCAL, () -> LocalProviderCall.with("openai", () -> {
      assertTrue(LocalProviderCall.active());
      return null;
    }));
    assertFalse(LocalProviderCall.active());
  }
}

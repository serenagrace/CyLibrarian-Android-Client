package io.serenegrace.cylibrarian;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.IOException;
import org.junit.Test;

public class UpdateManagerTest {
  @Test
  public void comparesReleaseVersionsNumerically() throws Exception {
    assertTrue(UpdateManager.compareVersions("v1.0.0", "0.0.3") > 0);
    assertTrue(UpdateManager.compareVersions("1.2.0", "1.10.0") < 0);
    assertEquals(0, UpdateManager.compareVersions("v1.0.0", "1.0.0"));
  }

  @Test
  public void rejectsUnrecognizedVersions() throws Exception {
    try {
      UpdateManager.compareVersions("v1.0.0-beta", "1.0.0");
      fail("Expected an invalid version to be rejected");
    } catch (IOException expected) {
      assertEquals("Unrecognized release version.", expected.getMessage());
    }
  }
}

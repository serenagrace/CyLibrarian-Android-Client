package io.serenegrace.cylibrarian;

import static org.junit.Assert.*;

import android.content.pm.ProviderInfo;
import android.net.Uri;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.List;
import java.util.zip.GZIPInputStream;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowContentResolver;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class BatchUploadTest {
  @Rule public TemporaryFolder temporary = new TemporaryFolder();

  private BatchUpload.Item item(long size) {
    return new BatchUpload.Item(Uri.parse("content://batch.photos/1"), "photo.jpg", "", size,
        () -> true, queued -> {});
  }

  @Test
  public void partitionsLargeInputsWithoutOverflowOrDroppingOversizedSingles() {
    List<List<BatchUpload.Item>> groups = BatchUpload.partition(
        Arrays.asList(item(1000), item(1000), item(3000), item(BatchUpload.MAX_BYTES)), 11000);
    assertEquals(3, groups.size());
    assertEquals(2, groups.get(0).size());
    assertEquals(1, groups.get(1).size());
    assertEquals(BatchUpload.MAX_BYTES, groups.get(2).get(0).size);
    groups = BatchUpload.partition(Arrays.asList(item(1024L * 1024 * 1024),
        item(1024L * 1024 * 1024)), BatchUpload.MAX_BYTES - 32L * 1024 * 1024);
    assertEquals(2, groups.size());
    groups = BatchUpload.partition(java.util.Collections.nCopies(300, item(1)), Long.MAX_VALUE);
    assertEquals(2, groups.size());
    assertEquals(256, groups.get(0).size());
    assertEquals(44, groups.get(1).size());
  }

  @Test
  public void archivePreservesUnicodeNamesAndRejectsChangedContent() throws Exception {
    ArchiveApiTest.PhotoProvider provider = new ArchiveApiTest.PhotoProvider();
    ProviderInfo info = new ProviderInfo();
    info.authority = "batch.photos";
    provider.attachInfo(RuntimeEnvironment.getApplication(), info);
    provider.file = temporary.newFile("source.jpg");
    byte[] photo = "photo".getBytes(StandardCharsets.UTF_8);
    Files.write(provider.file.toPath(), photo);
    ShadowContentResolver.registerProviderInternal("batch.photos", provider);
    String digest = BatchUpload.hex(MessageDigest.getInstance("SHA-256").digest(photo));
    String name = "summer-" + "é".repeat(55) + ".jpg";
    BatchUpload.Item entry = new BatchUpload.Item(Uri.parse("content://batch.photos/1"), name,
        digest, photo.length, () -> true, queued -> {});
    File archive = temporary.newFile("batch.tgz");
    BatchUpload.createArchive(RuntimeEnvironment.getApplication().getContentResolver(),
        archive, Arrays.asList(entry), () -> true);
    try (TarArchiveInputStream tar = new TarArchiveInputStream(
        new GZIPInputStream(Files.newInputStream(archive.toPath())))) {
      assertEquals(name, tar.getNextEntry().getName());
      assertArrayEquals(photo, tar.readAllBytes());
      assertNull(tar.getNextEntry());
    }
    Files.write(provider.file.toPath(), "other".getBytes(StandardCharsets.UTF_8));
    assertThrows(IOException.class, () -> BatchUpload.createArchive(
        RuntimeEnvironment.getApplication().getContentResolver(), archive,
        Arrays.asList(entry), () -> true));
  }
}

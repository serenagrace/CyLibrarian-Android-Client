package io.serenegrace.cylibrarian;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.graphics.Bitmap;
import java.io.File;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class PreviewDiskCacheTest {
  @Rule public TemporaryFolder temporary = new TemporaryFolder();

  @Test
  public void isolatesKeysAndDropsExpiredOrCorruptEntries() throws Exception {
    File directory = temporary.newFolder();
    PreviewDiskCache cache = new PreviewDiskCache(directory, 1024 * 1024, 1000);
    Bitmap bitmap = Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888);
    cache.put("server-a:item:false:false", bitmap);
    assertNotNull(cache.get("server-a:item:false:false"));
    assertNull(cache.get("server-b:item:false:false"));
    assertNull(cache.get("server-a:item:true:false"));
    File entry = new File(directory, "archive-previews").listFiles()[0];
    assertTrue(entry.setLastModified(System.currentTimeMillis() - 2000));
    assertNull(cache.get("server-a:item:false:false"));
    cache.put("server-a:item:false:false", bitmap);
    entry = new File(directory, "archive-previews").listFiles()[0];
    Files.write(entry.toPath(), new byte[] {1, 2, 3});
    assertNull(cache.get("server-a:item:false:false"));
  }

  @Test
  public void enforcesStorageLimit() throws Exception {
    File directory = temporary.newFolder();
    PreviewDiskCache cache = new PreviewDiskCache(directory, 1, 1000);
    Bitmap bitmap = Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888);
    cache.put("item", bitmap);
    assertNull(cache.get("item"));
  }

  @Test
  public void accountsForReplacementsAcrossCacheInstances() throws Exception {
    File directory = temporary.newFolder();
    Bitmap bitmap = Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888);
    PreviewDiskCache first = new PreviewDiskCache(directory, 1024 * 1024, 60_000);
    first.put("old", bitmap);
    File entry = new File(directory, "archive-previews").listFiles()[0];
    long bytes = entry.length();
    assertTrue(bytes > 0);
    PreviewDiskCache second = new PreviewDiskCache(directory, bytes + bytes / 2, 60_000);
    second.put("old", bitmap);
    assertNotNull(first.get("old"));
    assertTrue(entry.setLastModified(System.currentTimeMillis() - 10_000));
    second.put("new", bitmap);
    assertNull(first.get("old"));
    assertNotNull(first.get("new"));
  }

  @Test
  public void cachedReadDoesNotWaitForUnrelatedCacheMaintenance() throws Exception {
    File directory = temporary.newFolder();
    PreviewDiskCache cache = new PreviewDiskCache(directory, 1024 * 1024, 60_000);
    Bitmap bitmap = Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888);
    cache.put("cached", bitmap);
    Field field = PreviewDiskCache.class.getDeclaredField("LOCK");
    field.setAccessible(true);
    Object maintenanceLock = field.get(null);
    CountDownLatch locked = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    ExecutorService executor = Executors.newFixedThreadPool(2);
    try {
      Future<?> maintenance = executor.submit(() -> {
        synchronized (maintenanceLock) {
          locked.countDown();
          try {
            release.await();
          } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
          }
        }
      });
      assertTrue(locked.await(5, TimeUnit.SECONDS));
      Future<Bitmap> read = executor.submit(() -> cache.get("cached"));
      assertNotNull(read.get(1, TimeUnit.SECONDS));
      release.countDown();
      maintenance.get(5, TimeUnit.SECONDS);
    } finally {
      release.countDown();
      executor.shutdownNow();
    }
  }
}

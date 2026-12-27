package io.serenegrace.cylibrarian;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.graphics.Bitmap;
import java.io.File;
import java.nio.file.Files;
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
}

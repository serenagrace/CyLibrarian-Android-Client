package io.serenegrace.cylibrarian;

import static org.junit.Assert.*;

import android.graphics.Bitmap;
import android.graphics.Color;
import android.media.ExifInterface;
import java.io.File;
import java.io.FileOutputStream;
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
public class OrientedImageTest {
  @Rule public TemporaryFolder temporary = new TemporaryFolder();

  @Test public void fullImageHonorsEveryExifOrientation() throws Exception {
    int[] colors = {Color.RED, Color.GREEN, Color.BLUE, Color.YELLOW};
    int[][] corners = {
        {0, 1, 2, 3}, {1, 0, 3, 2}, {3, 2, 1, 0}, {2, 3, 0, 1},
        {0, 2, 1, 3}, {2, 0, 3, 1}, {3, 1, 2, 0}, {1, 3, 0, 2}
    };
    for (int orientation = 1; orientation <= 8; orientation++) {
      Bitmap source = Bitmap.createBitmap(80, 40, Bitmap.Config.ARGB_8888);
      for (int y = 0; y < 40; y++) for (int x = 0; x < 80; x++)
        source.setPixel(x, y, colors[(y < 20 ? 0 : 2) + (x < 40 ? 0 : 1)]);
      File file = temporary.newFile("orientation-" + orientation + ".jpg");
      try (FileOutputStream stream = new FileOutputStream(file)) {
        assertTrue(source.compress(Bitmap.CompressFormat.JPEG, 100, stream));
      }
      ExifInterface exif = new ExifInterface(file.getAbsolutePath());
      exif.setAttribute(ExifInterface.TAG_ORIENTATION, Integer.toString(orientation));
      exif.saveAttributes();
      Bitmap decoded = OrientedImage.decode(file);
      assertNotNull(decoded);
      assertEquals(orientation >= 5 ? 40 : 80, decoded.getWidth());
      assertEquals(orientation >= 5 ? 80 : 40, decoded.getHeight());
      int[] pixels = {
          decoded.getPixel(5, 5), decoded.getPixel(decoded.getWidth() - 6, 5),
          decoded.getPixel(5, decoded.getHeight() - 6),
          decoded.getPixel(decoded.getWidth() - 6, decoded.getHeight() - 6)
      };
      for (int i = 0; i < pixels.length; i++) {
        int expected = colors[corners[orientation - 1][i]];
        assertTrue("orientation " + orientation + " corner " + i,
            Math.abs(Color.red(expected) - Color.red(pixels[i])) < 30
                && Math.abs(Color.green(expected) - Color.green(pixels[i])) < 30
                && Math.abs(Color.blue(expected) - Color.blue(pixels[i])) < 30);
      }
    }
  }
}

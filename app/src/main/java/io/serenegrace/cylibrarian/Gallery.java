package io.serenegrace.cylibrarian;

import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.provider.MediaStore;
import java.util.ArrayList;
import java.util.Collections;

final class Gallery {
  static final class Volume {
    final String name;
    final Uri images, videos;

    Volume(String name, Uri images, Uri videos) {
      this.name = name;
      this.images = images;
      this.videos = videos;
    }

    String bucket(String id) {
      return name + ":" + id;
    }
  }

  static ArrayList<Volume> volumes(Context context) {
    ArrayList<Volume> result = new ArrayList<>();
    if (Build.VERSION.SDK_INT >= 29) {
      ArrayList<String> names = new ArrayList<>(MediaStore.getExternalVolumeNames(context));
      Collections.sort(names);
      for (String name : names)
        result.add(new Volume(name, MediaStore.Images.Media.getContentUri(name),
            MediaStore.Video.Media.getContentUri(name)));
    } else {
      result.add(new Volume("external", MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
          MediaStore.Video.Media.EXTERNAL_CONTENT_URI));
    }
    return result;
  }
}

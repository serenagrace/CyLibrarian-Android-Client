package io.serenegrace.cylibrarian;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import java.security.cert.CertificateExpiredException;
import java.security.cert.CertificateNotYetValidException;
import javax.net.ssl.SSLException;

final class BackupNotifications {
  private static final String CHANNEL = "backup_errors";
  private static final int ID = 19722;

  static String message(Throwable error) {
    boolean tls = false;
    for (Throwable cause = error; cause != null; cause = cause.getCause()) {
      if (cause instanceof CertificateExpiredException)
        return "The Canalave certificate has expired. Update or install the CA certificate in Settings.";
      if (cause instanceof CertificateNotYetValidException)
        return "The Canalave certificate is not yet valid. Check the device clock and certificate.";
      if (cause instanceof SSLException) tls = true;
      if (cause == cause.getCause()) break;
    }
    return tls
        ? "Could not verify Canalave's certificate. Check the address and CA certificate in Settings."
        : "Backup could not finish. Open Settings to check the status.";
  }

  static void error(Context context, Throwable error) {
    problem(context, message(error));
  }

  static void problem(Context context, String message) {
    NotificationManager manager = context.getSystemService(NotificationManager.class);
    manager.createNotificationChannel(new NotificationChannel(
        CHANNEL, "Backup errors", NotificationManager.IMPORTANCE_DEFAULT));
    if (Build.VERSION.SDK_INT >= 33
        && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED) return;
    PendingIntent intent = PendingIntent.getActivity(context, 0,
        new Intent(context, SettingsActivity.class),
        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    Notification notification = new Notification.Builder(context, CHANNEL)
        .setSmallIcon(R.drawable.ic_backup_notification)
        .setContentTitle("Canalave backup needs attention")
        .setContentText(message)
        .setStyle(new Notification.BigTextStyle().bigText(message))
        .setContentIntent(intent)
        .setAutoCancel(true)
        .build();
    manager.notify(ID, notification);
  }

  static void clear(Context context) {
    context.getSystemService(NotificationManager.class).cancel(ID);
  }
}

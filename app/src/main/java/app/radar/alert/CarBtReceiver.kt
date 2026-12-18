package app.radar.alert

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build

/**
 * Starts Radar when the phone connects to the car's Bluetooth, and stops it when it disconnects
 * (only if the car started it). The car is chosen in Settings.
 */
class CarBtReceiver : BroadcastReceiver() {

    override fun onReceive(ctx: Context, intent: Intent) {
        val prefs = ctx.getSharedPreferences("radar", Context.MODE_PRIVATE)
        val car = prefs.getString("carBt", null) ?: return
        val dev: BluetoothDevice? = if (Build.VERSION.SDK_INT >= 33)
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        else @Suppress("DEPRECATION") intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
        val addr = try { dev?.address } catch (e: SecurityException) { null } ?: return
        if (addr != car) return

        when (intent.action) {
            BluetoothDevice.ACTION_ACL_CONNECTED -> {
                if (AlertService.running) return
                try {
                    ctx.startForegroundService(Intent(ctx, AlertService::class.java).putExtra(AlertService.EXTRA_BY_CAR, true))
                } catch (e: Exception) {
                    // Android refused to start it in the background: offer a one-tap start instead
                    askToStart(ctx)
                }
            }
            BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                if (AlertService.running && AlertService.startedByCar)
                    ctx.startService(Intent(ctx, AlertService::class.java).setAction(AlertService.STOP))
            }
        }
    }

    private fun askToStart(ctx: Context) {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel("car", "التشغيل مع السيارة", NotificationManager.IMPORTANCE_HIGH))
        val open = PendingIntent.getActivity(ctx, 5,
            Intent(ctx, MainActivity::class.java).setAction(MainActivity.ACTION_START).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        nm.notify(9, Notification.Builder(ctx, "car")
            .setSmallIcon(R.drawable.ic_notif)
            .setContentTitle("اتصلت بالسيارة")
            .setContentText("اضغط لتشغيل رادار")
            .setContentIntent(open).setAutoCancel(true).build())
    }
}

package app.radar.alert

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.widget.Toast

/** Answers "is the mobile camera still there?" from the notification buttons. */
class MobileCamReceiver : BroadcastReceiver() {
    companion object {
        const val ACTION = "app.radar.alert.MOBILE_CAM"
        const val EXTRA_ID = "id"
        const val EXTRA_GONE = "gone"
        const val EXTRA_NOTIF = "notif"
    }

    override fun onReceive(ctx: Context, i: Intent) {
        val id = i.getStringExtra(EXTRA_ID) ?: return
        (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(i.getIntExtra(EXTRA_NOTIF, 0))
        if (i.getBooleanExtra(EXTRA_GONE, false)) {
            CamStore.load(ctx)
            CamStore.removeUser(ctx, id)
            Toast.makeText(ctx, "تم حذف الكاميرا المتحركة", Toast.LENGTH_SHORT).show()
        } else Toast.makeText(ctx, "تمام، الكاميرا باقية", Toast.LENGTH_SHORT).show()
    }
}

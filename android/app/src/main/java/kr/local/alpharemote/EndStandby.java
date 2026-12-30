package kr.local.alpharemote;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** An explicit, app-private stop action. There is deliberately no start action. */
public final class EndStandby extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        StandbyService.stop(context);
    }
}

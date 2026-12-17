package com.coito.bluedrop;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** After a phone restart or an app update: start receiving again, if it was on and a PC is paired. */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        String a = i == null ? null : i.getAction();
        if (!Intent.ACTION_BOOT_COMPLETED.equals(a) && !Intent.ACTION_MY_PACKAGE_REPLACED.equals(a)) return;
        Store s = new Store(c);
        if (!s.receive() || s.targetPeer() == null || !BlueService.hasBtPermission(c)) return;
        try { BlueService.start(c, BlueService.A_START); } catch (Exception ignored) { }
    }
}

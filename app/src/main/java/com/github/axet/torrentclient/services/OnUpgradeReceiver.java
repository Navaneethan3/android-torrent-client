package com.github.axet.torrentclient.services;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.preference.PreferenceManager;
import android.util.Log;

import com.github.axet.androidlibrary.preferences.OptimizationPreferenceCompat;
import com.github.axet.torrentclient.activities.BootActivity;
import com.github.axet.torrentclient.app.TorrentApplication;

public class OnUpgradeReceiver extends BroadcastReceiver { // http://stackoverflow.com/questions/2133986
    String TAG = OnUpgradeReceiver.class.getSimpleName();

    @Override
    public void onReceive(Context context, Intent intent) {
        Log.d(TAG, "onReceive");
        OptimizationPreferenceCompat.setBootInstallTime(context, TorrentApplication.PREFERENCE_INSTALL, System.currentTimeMillis());
        final SharedPreferences shared = PreferenceManager.getDefaultSharedPreferences(context);
        if (shared.getBoolean(TorrentApplication.PREFERENCE_RUN, false)) {
            Log.d(TAG, "Restart Application");
            BootActivity.createApplication(context);
            return;
        }
    }
}

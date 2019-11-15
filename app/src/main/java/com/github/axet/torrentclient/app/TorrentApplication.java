package com.github.axet.torrentclient.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.Environment;
import android.os.Handler;
import android.support.v7.preference.PreferenceManager;
import android.util.Log;
import android.view.View;
import android.widget.TextView;

import com.github.axet.androidlibrary.app.AssetsDexLoader;
import com.github.axet.androidlibrary.app.MainApplication;
import com.github.axet.androidlibrary.app.NotificationManagerCompat;
import com.github.axet.androidlibrary.preferences.OptimizationPreferenceCompat;
import com.github.axet.androidlibrary.widgets.NotificationChannelCompat;
import com.github.axet.torrentclient.R;
import com.github.axet.torrentclient.services.TorrentService;

import java.io.File;
import java.util.ArrayList;
import java.util.Date;

public class TorrentApplication extends MainApplication {
    final String TAG = TorrentApplication.class.getSimpleName();

    public static final String DOTSLASH = "./";

    public static final String PREFERENCE_STORAGE = "storage_path";
    public static final String PREFERENCE_SCREENLOCK = "screen_lock";
    public static final String PREFERENCE_THEME = "theme";
    public static final String PREFERENCE_ANNOUNCE = "announces_list";
    public static final String PREFERENCE_START = "start_at_boot";
    public static final String PREFERENCE_WIFI = "wifi";
    public static final String PREFERENCE_LAST_PATH = "lastpath";
    public static final String PREFERENCE_DIALOG = "dialog";
    public static final String PREFERENCE_RUN = "run";
    public static final String PREFERENCE_PROXY = "proxy";
    public static final String PREFERENCE_PROXY_PREFIX = "proxy_";
    public static final String PREFERENCE_UPLOAD = "upload_rate";
    public static final String PREFERENCE_DOWNLOAD = "download_rate";
    public static final String PREFERENCE_SPEEDLIMIT = "speedlimit";
    public static final String PREFERENCE_OPTIMIZATION = "optimization";
    public static final String PREFERENCE_NEXT = "next";
    public static final String PREFERENCE_PLAYER = "player";
    public static final String PREFERENCE_BOOT = "boot";
    public static final String PREFERENCE_INSTALL = "install";

    public static final String SAVE_STATE = TorrentApplication.class.getName() + ".SAVE_STATE";

    OptimizationPreferenceCompat.ApplicationReceiver optimization;

    public Storage storage;

    public TorrentPlayer player;

    SaveState savestate;
    TorrentPlayer.Receiver playerStop;

    final ArrayList<Runnable> initArray = new ArrayList<>();
    Thread initThread;
    Handler handler = new Handler();

    public NotificationChannelCompat channelDownloads;
    public NotificationChannelCompat channelStatus;

    public static TorrentApplication from(Context context) {
        return (TorrentApplication) MainApplication.from(context);
    }

    public static String getPreferenceLastPath(Context context) {
        final SharedPreferences shared = PreferenceManager.getDefaultSharedPreferences(context);
        String def = Environment.getExternalStorageDirectory().getPath();
        String path = shared.getString(TorrentApplication.PREFERENCE_LAST_PATH, def);
        if (!new File(path).canRead()) {
            return def;
        }
        return path;
    }

    public static String formatFree(Context context, long free, long d, long u) {
        return context.getString(R.string.free, formatSize(context, free),
                formatSize(context, d) + context.getString(R.string.per_second),
                formatSize(context, u) + context.getString(R.string.per_second));
    }

    public static void setTextNA(View v, String text) {
        TextView t = (TextView) v;
        if (text.isEmpty()) {
            t.setEnabled(false);
            t.setText(R.string.n_a);
        } else {
            t.setEnabled(true);
            t.setText(text);
        }
    }

    public static void setDate(View v, long d) {
        String s = formatDate(d);
        setTextNA(v, s);
    }

    public static String formatDate(long d) {
        if (d == 0)
            return "";
        return SIMPLE.format(new Date(d / 1000000));
    }

    public static int getTheme(Context context, int light, int dark) {
        return MainApplication.getTheme(context, PREFERENCE_THEME, light, dark, context.getString(R.string.Theme_Dark));
    }

    public static String onTrimString(int level) {
        switch (level) {
            case TRIM_MEMORY_COMPLETE:
                return "TRIM_MEMORY_COMPLETE";
            case TRIM_MEMORY_MODERATE:
                return "TRIM_MEMORY_MODERATE";
            case TRIM_MEMORY_BACKGROUND:
                return "TRIM_MEMORY_BACKGROUND";
            case TRIM_MEMORY_UI_HIDDEN:
                return "TRIM_MEMORY_UI_HIDDEN";
            case TRIM_MEMORY_RUNNING_CRITICAL:
                return "TRIM_MEMORY_RUNNING_CRITICAL";
            case TRIM_MEMORY_RUNNING_LOW:
                return "TRIM_MEMORY_RUNNING_LOW";
            case TRIM_MEMORY_RUNNING_MODERATE:
                return "TRIM_MEMORY_RUNNING_MODERATE";
        }
        return "unknown";
    }

    class SaveState extends BroadcastReceiver {
        @Override
        public void onReceive(Context context, Intent intent) {
            Log.d(TAG, "onReceive" + intent);
            if (intent.getAction().equals(SAVE_STATE)) {
                Storage s = storage;
                if (s != null)
                    s.save();
            }
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        Log.d(TAG, "onCreate");

        channelDownloads = new NotificationChannelCompat(this, "downloads", "Downloads", NotificationManagerCompat.IMPORTANCE_DEFAULT);
        channelStatus = new NotificationChannelCompat(this, "status", "Status", NotificationManagerCompat.IMPORTANCE_LOW);

        PreferenceManager.setDefaultValues(this, R.xml.pref_general, false);

        AssetsDexLoader.clearCodeCacheDir(this);
    }

    public void createThread(Runnable run) {
        synchronized (initArray) {
            if (run != null)
                initArray.add(run);
        }
        if (initThread != null)
            return;
        initThread = new Thread("Main Init Thread") {
            @Override
            public void run() {
                create();
                synchronized (initArray) {
                    for (Runnable r : initArray)
                        handler.post(r);
                    initArray.clear();
                    initThread = null;
                }
            }
        };
        initThread.start();
    }

    public void create() {
        Log.d(TAG, "create");
        if (optimization == null) {
            optimization = new OptimizationPreferenceCompat.ApplicationReceiver(this, TorrentService.class);
            optimization.register();
        }
        if (storage == null) {
            storage = new Storage(this);
            storage.create();
        }
        if (savestate == null) {
            savestate = new SaveState();
            IntentFilter filter = new IntentFilter();
            filter.addAction(SAVE_STATE);
            filter.addAction(Intent.ACTION_PACKAGE_REPLACED);
            filter.addAction(Intent.ACTION_MY_PACKAGE_REPLACED);
            filter.addAction(Intent.ACTION_PACKAGE_RESTARTED);
            registerReceiver(savestate, filter);
        }
        if (player == null) {
            final SharedPreferences shared = PreferenceManager.getDefaultSharedPreferences(this);
            String uri = shared.getString(TorrentApplication.PREFERENCE_PLAYER, "");
            if (!uri.isEmpty()) {
                TorrentPlayer.State state = new TorrentPlayer.State(uri);
                Storage.Torrent t = storage.find(state.hash);
                if (t != null) {
                    player = new TorrentPlayer(this, storage, t.t); // TorrentPlayer.open depends on global 'player'
                    if (player.open(state.uri))
                        player.seek(state.t);
                    player.notifyProgress();
                }
            }
        }
        playerStop = new TorrentPlayer.Receiver(this) {
            @Override
            public void onReceive(Context context, Intent intent) {
                super.onReceive(context, intent);
                String a = intent.getAction();
                if (a == null)
                    return;
                if (a.equals(TorrentPlayer.PLAYER_STOP)) {
                    if (player != null) {
                        player.close();
                        player = null;
                    }
                }
            }
        };
    }

    public void playerClose() {
        if (player != null) {
            player.close();
            player = null;
        }
    }

    public void playerStop() {
        if (player != null) {
            player.notifyStop();
            TorrentPlayer.save(this, null);
        }
    }

    public void close() {
        Log.d(TAG, "close");
        if (initThread != null) {
            try {
                initThread.join();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            initThread = null;
        }
        if (optimization != null) {
            optimization.close();
            optimization = null;
        }
        if (storage != null) {
            storage.close();
            storage = null;
        }
        if (savestate != null) {
            unregisterReceiver(savestate);
            savestate = null;
        }
        if (playerStop != null) {
            playerStop.close();
            playerStop = null;
        }
        if (player != null) {
            TorrentPlayer.save(this, player);
            player.close();
            player = null;
        }
    }

    @Override
    public void onTerminate() {
        super.onTerminate();
        Log.d(TAG, "onTerminate");
    }

    @Override
    public void onLowMemory() {
        super.onLowMemory();
        Log.d(TAG, "onLowMemory");
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        Log.d(TAG, "onTrimMemory: " + onTrimString(level));
    }
}

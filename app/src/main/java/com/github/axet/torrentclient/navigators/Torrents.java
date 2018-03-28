package com.github.axet.torrentclient.navigators;

import android.app.KeyguardManager;
import android.content.BroadcastReceiver;
import android.content.ContentResolver;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Color;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.support.v4.content.ContextCompat;
import android.support.v7.app.AlertDialog;
import android.support.v7.widget.PopupMenu;
import android.support.v7.widget.RecyclerView;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import com.github.axet.androidlibrary.animations.RemoveItemAnimation;
import com.github.axet.androidlibrary.net.HttpClient;
import com.github.axet.androidlibrary.widgets.HeaderGridView;
import com.github.axet.androidlibrary.widgets.PopupShareActionProvider;
import com.github.axet.androidlibrary.widgets.ThemeUtils;
import com.github.axet.androidlibrary.widgets.UnreadCountDrawable;
import com.github.axet.torrentclient.R;
import com.github.axet.torrentclient.activities.MainActivity;
import com.github.axet.torrentclient.animations.RecordingAnimation;
import com.github.axet.torrentclient.app.MainApplication;
import com.github.axet.torrentclient.app.Storage;
import com.github.axet.torrentclient.dialogs.TorrentDialogFragment;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;

import libtorrent.Libtorrent;

public class Torrents extends RecyclerView.Adapter<Torrents.TorrentHolder> implements DialogInterface.OnDismissListener,
        MainActivity.TorrentFragmentInterface, UnreadCountDrawable.UnreadCount,
        MainActivity.NavigatorInterface {
    public static final String TAG = Torrents.class.getSimpleName();

    public static final String PLAY = Torrents.class.getCanonicalName() + "_PLAY";
    public static final String STOP = Torrents.class.getCanonicalName() + "_STOP";

    static final int TYPE_COLLAPSED = 0;
    static final int TYPE_EXPANDED = 1;
    static final int TYPE_DELETED = 2;

    int selected = -1;

    ArrayList<Storage.Torrent> filter = null;
    Context context;
    MainActivity main;
    TorrentDialogFragment dialog;
    RecyclerView list;
    Map<Storage.Torrent, Boolean> unread = new HashMap<>();
    BroadcastReceiver receiver;
    Storage storage;

    public static class TorrentHolder extends RecyclerView.ViewHolder {
        View base;
        TextView title;
        TextView time;
        View playerBase;
        View play;
        ProgressBar bar;
        ImageView stateImage;
        TextView tt;
        ImageView expand;
        ImageView open;
        View openSpace;
        ImageView rename;
        View share;
        View trash;

        public TorrentHolder(View convertView) {
            super(convertView);
            base = convertView.findViewById(R.id.recording_base); // GridView unable to handle GONE views, hide its base.
            title = (TextView) convertView.findViewById(R.id.torrent_title);
            time = (TextView) convertView.findViewById(R.id.torrent_status);
            playerBase = convertView.findViewById(R.id.recording_player);
            play = convertView.findViewById(R.id.torrent_play);
            bar = (ProgressBar) convertView.findViewById(R.id.torrent_process);
            stateImage = (ImageView) convertView.findViewById(R.id.torrent_state_image);
            tt = (TextView) convertView.findViewById(R.id.torrent_process_text);
            expand = (ImageView) convertView.findViewById(R.id.torrent_expand);
            open = (ImageView) convertView.findViewById(R.id.recording_player_open);
            openSpace = convertView.findViewById(R.id.recording_player_open_space);
            rename = (ImageView) convertView.findViewById(R.id.recording_player_rename);
            share = convertView.findViewById(R.id.recording_player_share);
            trash = convertView.findViewById(R.id.recording_player_trash);
        }
    }

    public static class Tag {
        public int tag;
        public int position;

        public Tag(int t, int p) {
            this.tag = t;
            this.position = p;
        }

        public static boolean animate(View v, int s, int p) {
            if (v.getTag() == null)
                return true;
            if (animate(v, s))
                return true;
            return ((Tag) v.getTag()).position != p;
        }

        public static boolean animate(View v, int s) {
            if (v.getTag() == null)
                return false;
            return ((Tag) v.getTag()).tag == s;
        }

        public static void setTag(View v, int t, int p) {
            v.setTag(new Tag(t, p));
        }
    }

    public static void play(Context context, long t) {
        Intent i = new Intent(PLAY);
        i.putExtra("torrent", t);
        context.sendBroadcast(i);
    }

    public static void stop(Context context, long t) {
        Intent i = new Intent(STOP);
        i.putExtra("torrent", t);
        context.sendBroadcast(i);
    }

    public Torrents(MainActivity main, RecyclerView list) {
        super();

        this.main = main;
        this.context = main;
        this.list = list;
        this.storage = getApp().getStorage();

        receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                String a = intent.getAction();
                if (a.equals(PLAY)) {
                    Storage.Torrent t = storage.find(intent.getLongExtra("torrent", -1));
                    play(t);
                }
                if (a.equals(STOP)) {
                    Storage.Torrent t = storage.find(intent.getLongExtra("torrent", -1));
                    stop(t);
                }
                if (a.equals(Storage.REMOTE_ACTION)) {
                    notifyDataSetChanged();
                }
            }
        };
        IntentFilter fi = new IntentFilter();
        fi.addAction(PLAY);
        fi.addAction(STOP);
        fi.addAction(Storage.REMOTE_ACTION);
        getContext().registerReceiver(receiver, fi);
    }

    public Context getContext() {
        return context;
    }

    public MainApplication getApp() {
        return (MainApplication) main.getApplication();
    }

    @Override
    public void update() {
        if (dialog != null)
            dialog.update();
    }

    public void updateStorage() {
        for (int i = 0; i < storage.count(); i++) {
            Storage.Torrent t = storage.torrent(i);
            if (Libtorrent.torrentActive(t.t)) {
                t.update();
            }
        }
        notifyDataSetChanged();
    }

    public void close() {
        if (receiver != null) {
            getContext().unregisterReceiver(receiver);
            receiver = null;
        }
    }

    @Override
    public void onDismiss(DialogInterface dialog) {
        if (this.dialog != null)
            this.dialog.close();
        this.dialog = null;
        notifyDataSetChanged();
    }

    @Override
    public int getItemCount() {
        if (filter != null)
            return filter.size();
        return storage.count();
    }

    public Storage.Torrent getItem(int i) {
        if (filter != null)
            return filter.get(i);
        return storage.torrent(i);
    }

    @Override
    public TorrentHolder onCreateViewHolder(ViewGroup parent, int viewType) {
        LayoutInflater inflater = LayoutInflater.from(getContext());
        View convertView = inflater.inflate(R.layout.torrent, parent, false);
        convertView.setTag(null);
        return new TorrentHolder(convertView);
    }

    @Override
    public void onBindViewHolder(final TorrentHolder h, int position) {
        if (Tag.animate(h.itemView, TYPE_DELETED)) {
            RemoveItemAnimation.restore(h.base);
            h.itemView.setTag(null);
        }

        final Storage.Torrent t = getItem(h.getAdapterPosition());

        Boolean u = unread.get(t);
        if (u != null && u)
            h.itemView.setBackgroundColor(ThemeUtils.getThemeColor(getContext(), R.attr.unreadColor));
        else
            h.itemView.setBackgroundColor(0);

        h.title.setText(t.name());

        h.time.setText(t.status());

        // cover area, prevent click over to convertView
        h.playerBase.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
            }
        });

        // we need runnable because we have View references
        final Runnable delete = new Runnable() {
            @Override
            public void run() {
                AlertDialog.Builder builder = new AlertDialog.Builder(getContext());
                builder.setTitle(R.string.delete_torrent);

                String name = Libtorrent.metaTorrent(t.t) ? ".../" + t.name() : t.name();

                builder.setMessage(name + "\n\n" + context.getString(R.string.are_you_sure));
                if (Libtorrent.metaTorrent(t.t)) {
                    builder.setNeutralButton(R.string.delete_with_data, new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface dialog, int which) {
                            dialog.cancel();
                            RemoveItemAnimation.apply(list, h.base, new Runnable() {
                                @Override
                                public void run() {
                                    if (Torrents.this.dialog != null) { // prevent showing deleted torrent
                                        Torrents.this.dialog.dismissAllowingStateLoss();
                                        Torrents.this.dialog.close();
                                        Torrents.this.dialog = null;
                                    }
                                    t.stop();
                                    Uri f = storage.child(t.path, t.name());
                                    storage.delete(f);
                                    storage.remove(t);
                                    if (filter != null)
                                        filter.remove(t);
                                    Tag.setTag(h.itemView, TYPE_DELETED, -1);
                                    select(-1);
                                    main.updateUnread();
                                }
                            });
                        }
                    });
                }
                builder.setPositiveButton(R.string.yes, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        dialog.cancel();
                        RemoveItemAnimation.apply(list, h.base, new Runnable() {
                            @Override
                            public void run() {
                                if (Torrents.this.dialog != null) { // prevent showing deleted torrent
                                    Torrents.this.dialog.dismissAllowingStateLoss();
                                    Torrents.this.dialog.close();
                                    Torrents.this.dialog = null;
                                }
                                t.stop();
                                storage.remove(t);
                                if (filter != null)
                                    filter.remove(t);
                                Tag.setTag(h.itemView, TYPE_DELETED, -1);
                                select(-1);
                                main.updateUnread();
                            }
                        });
                    }
                });
                builder.setNegativeButton(R.string.no, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        dialog.cancel();
                    }
                });
                builder.show();
            }
        };

        h.play.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                play(t);
            }
        });

        {
            long p = t.getProgress();

            int color = 0;
            String text = "";

            Drawable d = null;
            switch (Libtorrent.torrentStatus(t.t)) {
                case Libtorrent.StatusChecking:
                    d = ContextCompat.getDrawable(getContext(), R.drawable.ic_pause_24dp);
                    color = ThemeUtils.getThemeColor(getContext(), R.attr.player_selection);
                    text = p + "%";
                    break;
                case Libtorrent.StatusPaused:
                    d = ContextCompat.getDrawable(getContext(), R.drawable.ic_pause_24dp);
                    color = ThemeUtils.getThemeColor(getContext(), R.attr.colorButtonNormal);
                    text = p + "%";
                    break;
                case Libtorrent.StatusQueued:
                    d = ContextCompat.getDrawable(getContext(), R.drawable.ic_pause_24dp);
                    color = Color.GREEN;
                    text = "Qued";
                    break;
                case Libtorrent.StatusDownloading:
                    d = ContextCompat.getDrawable(getContext(), R.drawable.play);
                    color = ThemeUtils.getThemeColor(getContext(), R.attr.colorAccent);
                    text = p + "%";
                    break;
                case Libtorrent.StatusSeeding:
                    d = ContextCompat.getDrawable(getContext(), R.drawable.play);
                    color = ThemeUtils.getThemeColor(getContext(), R.attr.colorAccent);
                    text = "Seed";
                    break;
            }
            PorterDuffColorFilter filter = new PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN);
            h.stateImage.setColorFilter(filter);

            if (t.fail()) {
                d = ContextCompat.getDrawable(getContext(), R.drawable.ic_exclamation);
                int color2 = ThemeUtils.getThemeColor(getContext(), R.attr.colorAccent);
                PorterDuffColorFilter filter2 = new PorterDuffColorFilter(color2, PorterDuff.Mode.SRC_IN);
                h.stateImage.setColorFilter(filter2);
            }

            h.stateImage.setImageDrawable(d);

            h.bar.getBackground().setColorFilter(filter);
            h.bar.getProgressDrawable().setColorFilter(color, PorterDuff.Mode.SRC_IN);
            h.bar.setProgress((int) p);

            h.tt.setText(text);
        }

        if (selected == h.getAdapterPosition()) {
            if (Tag.animate(h.itemView, TYPE_COLLAPSED, h.getAdapterPosition()))
                RecordingAnimation.apply(list, h.itemView, true, main.scrollState == RecyclerView.SCROLL_STATE_IDLE && Tag.animate(h.itemView, TYPE_COLLAPSED));
            Tag.setTag(h.itemView, TYPE_EXPANDED, h.getAdapterPosition());

            h.rename.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    main.renameDialog(t.t);
                }
            });
            if (!Libtorrent.metaTorrent(t.t)) {
                h.rename.setColorFilter(Color.GRAY);
                h.rename.setOnClickListener(null);
            } else {
                h.rename.setColorFilter(ThemeUtils.getThemeColor(getContext(), R.attr.colorAccent));
            }

            final Intent intent = MainActivity.openFolderIntent(context, t);
            if (!MainActivity.isCallable(context, intent)) {
                h.open.setVisibility(View.GONE);
                h.openSpace.setVisibility(View.GONE);
            } else {
                h.open.setVisibility(View.VISIBLE);
                h.openSpace.setVisibility(View.VISIBLE);
            }
            h.open.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    main.startActivity(intent);
                }
            });

            KeyguardManager myKM = (KeyguardManager) context.getSystemService(Context.KEYGUARD_SERVICE);
            if (myKM.inKeyguardRestrictedInputMode()) {
                h.open.setColorFilter(Color.GRAY);
                h.open.setOnClickListener(null);
            } else {
                h.open.setColorFilter(ThemeUtils.getThemeColor(getContext(), R.attr.colorAccent));
            }

            h.share.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    PopupShareActionProvider shareProvider = new PopupShareActionProvider(getContext(), h.share);
                    Intent emailIntent = new Intent(Intent.ACTION_SEND);
                    emailIntent.setType(HttpClient.CONTENTTYPE_TEXT);
                    emailIntent.putExtra(Intent.EXTRA_EMAIL, "");
                    emailIntent.putExtra(Intent.EXTRA_SUBJECT, Libtorrent.torrentName(t.t));
                    emailIntent.putExtra(Intent.EXTRA_TEXT, Libtorrent.torrentMagnet(t.t));
                    shareProvider.setShareIntent(emailIntent);
                    shareProvider.show();
                }
            });

            h.trash.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    delete.run();
                }
            });

            h.expand.setImageDrawable(ContextCompat.getDrawable(getContext(), R.drawable.ic_expand_less_black_24dp));
            h.expand.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    select(-1);
                }
            });
        } else {
            if (Tag.animate(h.itemView, TYPE_EXPANDED, h.getAdapterPosition()))
                RecordingAnimation.apply(list, h.itemView, false, main.scrollState == RecyclerView.SCROLL_STATE_IDLE && Tag.animate(h.itemView, TYPE_EXPANDED));
            Tag.setTag(h.itemView, TYPE_COLLAPSED, h.getAdapterPosition());

            h.expand.setImageDrawable(ContextCompat.getDrawable(getContext(), R.drawable.ic_expand_more_black_24dp));
            h.expand.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    select(h.getAdapterPosition());
                }
            });
        }

        h.itemView.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                if (dialog == null) { // prevent double dialogs
                    if (t.t == -1) {
                        Log.d(TAG, "show deleted torrent");
                        return;
                    }
                    showDetails(t.t);
                }
            }
        });

        h.itemView.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                PopupMenu popup = new PopupMenu(getContext(), v);
                MenuInflater inflater = popup.getMenuInflater();
                inflater.inflate(R.menu.menu_context, popup.getMenu());
                popup.setOnMenuItemClickListener(new PopupMenu.OnMenuItemClickListener() {
                    @Override
                    public boolean onMenuItemClick(MenuItem item) {
                        if (item.getItemId() == R.id.action_delete) {
                            delete.run();
                            return true;
                        }
                        if (item.getItemId() == R.id.action_rename) {
                            main.renameDialog(t.t);
                            return true;
                        }
                        if (item.getItemId() == R.id.action_check) {
                            main.checkTorrent(t.t);
                            notifyDataSetChanged();
                            return true;
                        }
                        return false;
                    }
                });
                popup.show();
                return true;
            }
        });
    }

    public void select(int pos) {
        selected = pos;
        notifyDataSetChanged();
    }

    public int getSelected() {
        return selected;
    }

    @Override
    public void install(RecyclerView list) {
        main.toolbarBottom.setVisibility(View.INVISIBLE);

        unread.clear();

        list.setAdapter(this);

        for (int i = 0; i < storage.count(); i++) {
            Storage.Torrent t = storage.torrent(i);
            unread.put(t, t.message);
        }

        storage.clearUnreadCount();

        main.invalidateOptionsMenu();
    }

    @Override
    public void remove(RecyclerView list) {
    }

    public void showDetails(Long f) {
        TorrentDialogFragment d = TorrentDialogFragment.create(f);
        if (dialog != null)
            dialog.close();
        dialog = d;
        d.show(main.getSupportFragmentManager(), "");
    }

    @Override
    public int getUnreadCount() {
        return storage.getUnreadCount();
    }

    public void play(Storage.Torrent t) {
        int s = Libtorrent.torrentStatus(t.t);

        if (s == Libtorrent.StatusChecking) {
            Libtorrent.stopTorrent(t.t);
            notifyDataSetChanged();
            return;
        }

        if (s == Libtorrent.StatusQueued) {
            // are we on wifi pause mode?
            if (Libtorrent.paused()) // drop torrent from queue
                storage.stop(t);
            else { // nope, we are on library pause, start torrent
                start(t);
            }
            notifyDataSetChanged();
            return;
        }

        if (s == Libtorrent.StatusPaused)
            start(t);
        else
            storage.stop(t);

        notifyDataSetChanged();
    }

    public void stop(Storage.Torrent t) {
        storage.stop(t);
        notifyDataSetChanged();
    }

    void start(Storage.Torrent t) {
        String s = t.path.getScheme();
        if (s.startsWith(ContentResolver.SCHEME_FILE)) {
            File p = new File(t.path.getPath());
            if (!p.exists() && !p.mkdirs()) {
                Toast.makeText(main, R.string.torrent_notfound, Toast.LENGTH_LONG).show();
                t.ejected = true;
                return;
            }
        }

        if (storage.ejected(t.path)) {
            Toast.makeText(main, R.string.torrent_notfound, Toast.LENGTH_LONG).show();
            t.ejected = true;
            return;
        }
        t.ejected = false;

        if (t.readonly) {
            if (t.readonly(storage)) {
                main.Error(main.getString(R.string.filedialog_readonly) + " " + storage.getDisplayName(t.path));
                return;
            }
            t.readonly = false;
        }

        if (t.check || t.altered(storage)) {
            Toast.makeText(main, R.string.torrent_altered, Toast.LENGTH_LONG).show();
            t.check();
            return;
        }

        long free = storage.getFree(t.path);
        long left = storage.getPendingOnDiskRemaining(t);

        if (free < left) {
            Toast.makeText(main, R.string.no_space_left, Toast.LENGTH_LONG).show();
            t.check();
            t.readonly = true;
            return;
        }

        storage.start(t);
    }

    @Override
    public void search(String q) {
        q = q.toLowerCase();
        filter = new ArrayList<>();
        for (int i = 0; i < storage.count(); i++) {
            Storage.Torrent t = storage.torrent(i);
            if (t.name().toLowerCase().contains(q))
                filter.add(t);
            else if (t.hash.toLowerCase().contains(q))
                filter.add(t);
        }
        notifyDataSetChanged();
    }

    @Override
    public void searchClose() {
        filter = null;
        notifyDataSetChanged();
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        return false;
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        menu.findItem(R.id.action_home).setVisible(false);
        menu.findItem(R.id.action_login).setVisible(false);
        return true;
    }
}

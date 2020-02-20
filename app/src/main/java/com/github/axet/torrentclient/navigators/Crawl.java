package com.github.axet.torrentclient.navigators;

import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.DatabaseUtils;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.database.sqlite.SQLiteQueryBuilder;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.os.Build;
import android.provider.BaseColumns;
import android.support.v7.widget.AppCompatImageButton;
import android.text.TextUtils;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.JavascriptInterface;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import com.github.axet.androidlibrary.app.AlarmManager;
import com.github.axet.androidlibrary.net.HttpClient;
import com.github.axet.androidlibrary.widgets.HeaderGridView;
import com.github.axet.androidlibrary.widgets.HeaderRecyclerView;
import com.github.axet.androidlibrary.widgets.ThemeUtils;
import com.github.axet.androidlibrary.widgets.WebViewCustom;
import com.github.axet.threads.LimitThreadPool;
import com.github.axet.torrentclient.R;
import com.github.axet.torrentclient.activities.MainActivity;
import com.github.axet.torrentclient.app.Storage;
import com.github.axet.torrentclient.net.HttpProxyClient;

import org.json.JSONException;
import org.json.JSONObject;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.select.Elements;

import java.util.ArrayList;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

import cz.msebera.android.httpclient.impl.client.CloseableHttpClient;
import cz.msebera.android.httpclient.impl.client.HttpClientBuilder;

public class Crawl extends Search {
    public static final String TAG = Crawl.class.getSimpleName();

    public static Locale EN = new Locale("en");

    public static int REFRESH_CRAWL = 8 * AlarmManager.HOUR1; // autorefresh interval - 8 hours
    public static int CRAWL_SHOW = 20; // how many items to load per page
    public static int CRAWL_DELAY = AlarmManager.SEC1; // try to download after error / next page - 1 second
    public static int CRAWL_END = 3; // how many tries (last page reload) to confirm end
    public static int CRAWL_DUPS = 20; // how many dups == end
    public static int SLEEP_PRIORITY = 20;

    FrameLayout progressFrame;
    TextView progressStatus;
    ImageView progressRefresh;
    ProgressBar progressBar;
    TreeMap<String, State> crawls = new TreeMap<>();
    ArrayList<State> crawlsTop = new ArrayList<>();
    int crawlsTopIndex = 0;
    Runnable crawlNext = new Runnable() {
        @Override
        public void run() {
            crawlNextThread();
        }
    };
    Thread crawlThread;
    HttpProxyClient crawlHttp;
    long crawlStart;
    long crawlDateStart;

    public static long queryNumEntries(SQLiteDatabase db, String table, String selection, String[] selectionArgs) {
        if (Build.VERSION.SDK_INT >= 11) {
            return DatabaseUtils.queryNumEntries(db, table, selection, selectionArgs);
        } else {
            String s = (!TextUtils.isEmpty(selection)) ? " where " + selection : "";
            return DatabaseUtils.longForQuery(db, "select count(*) from " + table + s, selectionArgs);
        }
    }

    public static boolean isString(String s) {
        if (s.length() < 2)
            return false;
        char[] chars = s.toCharArray();
        for (char c : chars) {
            if (Character.isLetter(c))
                return true;
            if (Character.isDigit(c) && c != '-')
                return true;
        }
        return true;
    }

    public static String getString(Cursor c, String name) {
        int i = c.getColumnIndex(name);
        if (i == -1)
            return null;
        if (c.isNull(i))
            return null;
        String s = c.getString(i);
        if (s == null || s.isEmpty())
            return null;
        return s;
    }

    public static Long getLong(Cursor c, String name) {
        int i = c.getColumnIndex(name);
        if (i == -1)
            return null;
        if (c.isNull(i))
            return null;
        return c.getLong(i);
    }

    public static Boolean getBoolean(Cursor c, String name) {
        return getBoolean(c, name, null);
    }

    public static Boolean getBoolean(Cursor c, String name, Boolean d) {
        Long l = getLong(c, name);
        if (l == null)
            return d;
        return l == 1;
    }

    public static String strip(String s, String cc) {
        for (char c : cc.toCharArray()) {
            while (s.startsWith("" + c)) {
                s = s.substring(1, s.length());
            }
            while (s.endsWith("" + c)) {
                s = s.substring(1, s.length());
            }
        }
        return s;
    }

    public static class CrawlEntry implements BaseColumns {
        public static final String TABLE_NAME = "crawl";
        public static final String COLUMN_ENGINE = "engine";
        public static final String COLUMN_FAV = "fav";
        public static final String COLUMN_TITLE = "title";
        public static final String COLUMN_IMAGE = "image";
        public static final String COLUMN_DETAILS = "details";
        public static final String COLUMN_MAGNET = "magnet";
        public static final String COLUMN_TORRENT = "torrent";
        public static final String COLUMN_DATE = "date";
        public static final String COLUMN_LAST = "last"; // last update timestamp
        public static final String COLUMN_DOWNLOADS = "downloads"; // downloads from last update
        public static final String COLUMN_DOWNLOADS_TOTAL = "downloads_total";
        public static final String COLUMN_SEED = "seed"; // seed from last update
        public static final String COLUMN_LEECH = "leech"; // leech from last update
    }

    public static class IndexEntry {
        public static final String TABLE_NAME = "FTS";
        public static final String COL_ENGINE = "ENGINE";
        public static final String COL_WORD = "WORD";
        public static final String COL_CRAWL = "CRAWL_ID";
    }

    public static class CrawlDbHelper extends SQLiteOpenHelper {
        public static final int DATABASE_VERSION = 3;
        public static final String DATABASE_NAME = "crawl.db";

        public static String SEARCH = CrawlEntry.COLUMN_ENGINE + " = ?";
        public static String DATES = CrawlEntry.COLUMN_ENGINE + " = ? and " + CrawlEntry.COLUMN_DATE + " is null and last < ?";
        public static String FAVS = CrawlEntry.COLUMN_ENGINE + " = ? and " + CrawlEntry.COLUMN_FAV + " = 1";
        public static String WORDMATCHES = IndexEntry.TABLE_NAME + "." + IndexEntry.COL_ENGINE + " = ? AND " + IndexEntry.COL_WORD + " MATCH ?";
        public static String INDEXQUERY = IndexEntry.TABLE_NAME + " INNER JOIN " + CrawlEntry.TABLE_NAME + " ON " + IndexEntry.TABLE_NAME + "." + IndexEntry.COL_CRAWL + "=" + CrawlEntry.TABLE_NAME + "." + CrawlEntry._ID;

        public static final String FTS_TABLE_CREATE =
                "CREATE VIRTUAL TABLE " + IndexEntry.TABLE_NAME +
                        " USING fts3 (" +
                        IndexEntry.COL_ENGINE + ", " +
                        IndexEntry.COL_WORD + ", " +
                        IndexEntry.COL_CRAWL + ")";

        private static final String TEXT_TYPE = " TEXT";
        public static String LONG_TYPE = " INTEGER";
        private static final String COMMA_SEP = ",";
        private static final String SQL_CREATE_ENTRIES =
                "CREATE TABLE " + CrawlEntry.TABLE_NAME + " (" +
                        CrawlEntry._ID + " INTEGER PRIMARY KEY AUTOINCREMENT" + COMMA_SEP +
                        CrawlEntry.COLUMN_ENGINE + TEXT_TYPE + COMMA_SEP +
                        CrawlEntry.COLUMN_FAV + LONG_TYPE + COMMA_SEP +
                        CrawlEntry.COLUMN_TITLE + TEXT_TYPE + COMMA_SEP +
                        CrawlEntry.COLUMN_IMAGE + TEXT_TYPE + COMMA_SEP +
                        CrawlEntry.COLUMN_DETAILS + TEXT_TYPE + COMMA_SEP +
                        CrawlEntry.COLUMN_MAGNET + TEXT_TYPE + COMMA_SEP +
                        CrawlEntry.COLUMN_TORRENT + TEXT_TYPE + COMMA_SEP +
                        CrawlEntry.COLUMN_DATE + TEXT_TYPE + COMMA_SEP +
                        CrawlEntry.COLUMN_LAST + LONG_TYPE + COMMA_SEP +
                        CrawlEntry.COLUMN_SEED + LONG_TYPE + COMMA_SEP +
                        CrawlEntry.COLUMN_LEECH + LONG_TYPE + COMMA_SEP +
                        CrawlEntry.COLUMN_DOWNLOADS + LONG_TYPE + COMMA_SEP +
                        CrawlEntry.COLUMN_DOWNLOADS_TOTAL + LONG_TYPE +
                        " )";

        private static final String SQL_DELETE_ENTRIES = "DROP TABLE IF EXISTS " + CrawlEntry.TABLE_NAME;

        public CrawlDbHelper(Context context) {
            super(context, DATABASE_NAME, null, DATABASE_VERSION);
        }

        public void onCreate(SQLiteDatabase db) {
            db.execSQL(SQL_CREATE_ENTRIES);
            db.execSQL(FTS_TABLE_CREATE);
        }

        public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
            int cur = oldVersion;
            if (cur == 1) { // 1 --> 2
                db.execSQL("ALTER TABLE " + CrawlEntry.TABLE_NAME + " ADD COLUMN " + CrawlEntry.COLUMN_LAST + " " + LONG_TYPE + " ;");
                db.execSQL("ALTER TABLE " + CrawlEntry.TABLE_NAME + " ADD COLUMN " + CrawlEntry.COLUMN_SEED + " " + LONG_TYPE + " ;");
                db.execSQL("ALTER TABLE " + CrawlEntry.TABLE_NAME + " ADD COLUMN " + CrawlEntry.COLUMN_LEECH + " " + LONG_TYPE + " ;");
                db.execSQL("ALTER TABLE " + CrawlEntry.TABLE_NAME + " ADD COLUMN " + CrawlEntry.COLUMN_DOWNLOADS + " " + LONG_TYPE + " ;");
                db.execSQL("ALTER TABLE " + CrawlEntry.TABLE_NAME + " ADD COLUMN " + CrawlEntry.COLUMN_DOWNLOADS_TOTAL + " " + LONG_TYPE + " ;");
                cur = 2;
            }
            if (cur == 2) { // 2 --> 3
                db.execSQL("ALTER TABLE " + CrawlEntry.TABLE_NAME + " ADD COLUMN " + CrawlEntry.COLUMN_FAV + " " + LONG_TYPE + " ;");
                cur = 3;
            }
//            db.execSQL(SQL_DELETE_ENTRIES);
//            db.execSQL("DROP TABLE IF EXISTS " + IndexEntry.TABLE_NAME);
//            onCreate(db);
        }

        public void onDowngrade(SQLiteDatabase db, int oldVersion, int newVersion) {
            onUpgrade(db, oldVersion, newVersion);
        }

        void dropDup(long id) {
            SQLiteDatabase db = getWritableDatabase();
            db.delete(CrawlEntry.TABLE_NAME, CrawlEntry._ID + " == ?", new String[]{"" + id});
        }

        void dropCrawl(long id) {
            SQLiteDatabase db = getWritableDatabase();
            db.delete(CrawlEntry.TABLE_NAME, CrawlEntry._ID + " == ?", new String[]{"" + id});
            db.delete(IndexEntry.TABLE_NAME, IndexEntry.COL_CRAWL + " == ?", new String[]{"" + id});
        }

        public long addCrawl(String engine, SearchItem item) {
            long now = System.currentTimeMillis();
            SQLiteDatabase db = getWritableDatabase();
            ContentValues initialValues = new ContentValues();
            initialValues.put(CrawlEntry.COLUMN_ENGINE, engine);
            initialValues.put(CrawlEntry.COLUMN_FAV, item.fav);
            initialValues.put(CrawlEntry.COLUMN_TITLE, item.title);
            initialValues.put(CrawlEntry.COLUMN_IMAGE, item.image);
            initialValues.put(CrawlEntry.COLUMN_DETAILS, item.details);
            initialValues.put(CrawlEntry.COLUMN_MAGNET, item.magnet);
            initialValues.put(CrawlEntry.COLUMN_TORRENT, item.torrent);
            initialValues.put(CrawlEntry.COLUMN_DATE, item.date);
            initialValues.put(CrawlEntry.COLUMN_LAST, now);
            initialValues.put(CrawlEntry.COLUMN_SEED, item.seed);
            initialValues.put(CrawlEntry.COLUMN_LEECH, item.leech);
            initialValues.put(CrawlEntry.COLUMN_DOWNLOADS, item.downloads);
            initialValues.put(CrawlEntry.COLUMN_DOWNLOADS_TOTAL, item.downloads_total);
            long id = db.insert(CrawlEntry.TABLE_NAME, null, initialValues);
            item.id = id;
            return id;
        }

        public long updateCrawl(long id, SearchItem item) {
            long now = System.currentTimeMillis();
            SQLiteDatabase db = getWritableDatabase();
            ContentValues initialValues = new ContentValues();
            if (item.fav != null)
                initialValues.put(CrawlEntry.COLUMN_FAV, item.fav);
            if (item.image != null)
                initialValues.put(CrawlEntry.COLUMN_IMAGE, item.image);
            if (item.details != null)
                initialValues.put(CrawlEntry.COLUMN_DETAILS, item.details);
            if (item.magnet != null)
                initialValues.put(CrawlEntry.COLUMN_MAGNET, item.magnet);
            if (item.torrent != null)
                initialValues.put(CrawlEntry.COLUMN_TORRENT, item.torrent);
            if (item.date != null)
                initialValues.put(CrawlEntry.COLUMN_DATE, item.date);
            initialValues.put(CrawlEntry.COLUMN_LAST, now);
            if (item.seed != null)
                initialValues.put(CrawlEntry.COLUMN_SEED, item.seed);
            if (item.leech != null)
                initialValues.put(CrawlEntry.COLUMN_LEECH, item.leech);
            if (item.downloads != null)
                initialValues.put(CrawlEntry.COLUMN_DOWNLOADS, item.downloads);
            if (item.downloads_total != null)
                initialValues.put(CrawlEntry.COLUMN_DOWNLOADS_TOTAL, item.downloads_total);
            String where = CrawlEntry._ID + " = ?";
            String[] args = new String[]{"" + id};
            return db.update(CrawlEntry.TABLE_NAME, initialValues, where, args);
        }

        public SearchItem getSearchItem(Map<String, String> ss, Cursor c) {
            SearchItem s = new SearchItem();
            s.search = ss;
            s.id = getLong(c, CrawlEntry._ID);
            s.fav = getBoolean(c, CrawlEntry.COLUMN_FAV, false);
            s.title = getString(c, CrawlEntry.COLUMN_TITLE);
            s.image = getString(c, CrawlEntry.COLUMN_IMAGE);
            s.details = getString(c, CrawlEntry.COLUMN_DETAILS);
            s.magnet = getString(c, CrawlEntry.COLUMN_MAGNET);
            s.torrent = getString(c, CrawlEntry.COLUMN_TORRENT);
            s.date = getString(c, CrawlEntry.COLUMN_DATE);
            s.last = getLong(c, CrawlEntry.COLUMN_LAST);
            s.seed = getLong(c, CrawlEntry.COLUMN_SEED);
            s.leech = getLong(c, CrawlEntry.COLUMN_LEECH);
            s.downloads = getLong(c, CrawlEntry.COLUMN_DOWNLOADS);
            s.downloads_total = getLong(c, CrawlEntry.COLUMN_DOWNLOADS_TOTAL);
            return s;
        }

        public Cursor query(String q, String engine, String order, int offset, int limit) {
            return query(q, new String[]{engine}, null, order, offset + ", " + limit);
        }

        public long dateNullCount(String engine, long last) {
            return queryNumEntries(getReadableDatabase(), CrawlEntry.TABLE_NAME, DATES, new String[]{engine, Long.toString(last)});
        }

        public Cursor getDateNull(String engine, long last) {
            return query(DATES, new String[]{engine, Long.toString(last)}, null, null, null);
        }

        public long favsCount(String engine) {
            return queryNumEntries(getReadableDatabase(), CrawlEntry.TABLE_NAME, FAVS, new String[]{engine});
        }

        public void favsAllUpdate(String engine, boolean b) {
            SQLiteDatabase db = getWritableDatabase();
            ContentValues initialValues = new ContentValues();
            initialValues.put(CrawlEntry.COLUMN_FAV, b);
            String where = CrawlEntry.COLUMN_ENGINE + " = ?";
            String[] args = new String[]{engine};
            db.update(CrawlEntry.TABLE_NAME, initialValues, where, args);
        }

        public Cursor exist(String engine, SearchItem item) {
            String selection;
            String[] selectionArgs;
            if (item.details == null || item.details.isEmpty()) {
                selection = CrawlEntry.COLUMN_ENGINE + " = ? AND " + CrawlEntry.COLUMN_TITLE + " = ?";
                selectionArgs = new String[]{engine, item.title};
            } else {
                selection = CrawlEntry.COLUMN_ENGINE + " = ? AND " + CrawlEntry.COLUMN_DETAILS + " = ?";
                selectionArgs = new String[]{engine, item.details};
            }
            Cursor cursor = query(selection, selectionArgs, null, null, null);
            if (cursor == null)
                return null;
            if (!cursor.moveToNext())
                return null;
            return cursor;
        }

        public long count(String engine) {
            return queryNumEntries(getReadableDatabase(), CrawlEntry.TABLE_NAME, CrawlEntry.COLUMN_ENGINE + " = ?", new String[]{engine});
        }

        private Cursor query(String selection, String[] selectionArgs, String[] columns, String order, String limit) {
            SQLiteQueryBuilder builder = new SQLiteQueryBuilder();
            builder.setTables(CrawlEntry.TABLE_NAME);

            return builder.query(getReadableDatabase(), columns, selection, selectionArgs, null, null, order, limit);
        }

        public long addWord(String engine, String words, long definition) {
            SQLiteDatabase db = getWritableDatabase();
            ContentValues initialValues = new ContentValues();
            initialValues.put(IndexEntry.COL_ENGINE, engine);
            initialValues.put(IndexEntry.COL_WORD, words);
            initialValues.put(IndexEntry.COL_CRAWL, definition);
            return db.insert(IndexEntry.TABLE_NAME, null, initialValues);
        }

        public String getWordMatchesQuery(String query) {
            String[] qq = query.split("\\s+");
            String s = "";

            for (String q : qq) {
                s += q + "*" + " ";
            }

            return s;
        }

        public Cursor getWordMatches(String engine, String query, String[] columns, String order, int offset, int limit) {
            String[] selectionArgs = new String[]{engine, getWordMatchesQuery(query)};
            return queryIndex(WORDMATCHES, selectionArgs, columns, order, offset + ", " + limit);
        }

        public long getWordMatchesCount(String engine, String query) {
            return queryNumEntries(getReadableDatabase(), IndexEntry.TABLE_NAME, WORDMATCHES, new String[]{engine, getWordMatchesQuery(query)});
        }

        public void favsWordMatchesUpdate(String engine, String query, boolean b) {
            String[] selectionArgs = new String[]{b ? "1" : "0", engine, getWordMatchesQuery(query)};
            SQLiteQueryBuilder builder = new SQLiteQueryBuilder();
            builder.setTables(INDEXQUERY);
            String sql = "update " + CrawlEntry.TABLE_NAME + " set fav = ? where _id in (select _id from " + INDEXQUERY + " where " + WORDMATCHES + ")";
            SQLiteDatabase db = getWritableDatabase();
            db.execSQL(sql, selectionArgs);
        }

        private Cursor queryIndex(String selection, String[] selectionArgs, String[] columns, String order, String limit) {
            SQLiteQueryBuilder builder = new SQLiteQueryBuilder();
            builder.setTables(INDEXQUERY);
            return builder.query(getReadableDatabase(), columns, selection, selectionArgs, null, null, order, limit);
        }
    }

    public static class State {
        public String name; // json 'crawls' name
        public int page;
        public int end; // every next == null, end++
        public int endPage; // page where end (next==null) happened. to clear 'end'.
        public long last; // last time page were loaded
        public String url;
        public Map<String, String> s; // json 'crawl'
        public String next;

        public JSONObject save() {
            try {
                JSONObject o = new JSONObject();
                o.put("name", name);
                o.put("page", page);
                o.put("end", end);
                o.put("endpage", endPage);
                o.put("last", last);
                o.put("url", url);
                o.put("next", next);
                return o;
            } catch (JSONException e) {
                throw new RuntimeException(e);
            }
        }

        public void load(String state) {
            try {
                JSONObject o = new JSONObject(state);
                name = o.getString("name");
                page = o.getInt("page");
                end = o.optInt("end", 0);
                endPage = o.optInt("endpage", 0);
                last = o.getLong("last");
                url = o.getString("url");
                next = o.optString("next", null);
            } catch (JSONException e) {
                throw new RuntimeException(e);
            }
        }
    }

    public Crawl(MainActivity m) {
        super(m);
        crawlHttp = new HttpProxyClient(this) {
            @Override
            protected CloseableHttpClient build(HttpClientBuilder builder) {
                builder.setUserAgent(Search.USER_AGENT); // search requests shold go from desktop browser
                return super.build(builder);
            }
        };
        crawlHttp.update(context);

    }

    @Override
    public void install(final HeaderRecyclerView list) {
        super.install(list);
        int accent = ThemeUtils.getThemeColor(getContext(), R.attr.colorAccent);
        LinearLayout toolbar = (LinearLayout) header.findViewById(R.id.search_header_toolbar_parent);
        progressFrame = new FrameLayout(context);
        progressRefresh = new AppCompatImageButton(context);
        progressRefresh.setBackgroundResource(android.R.color.transparent);
        progressRefresh.setImageResource(R.drawable.ic_refresh_black_24dp);
        progressRefresh.setColorFilter(new PorterDuffColorFilter(accent, PorterDuff.Mode.SRC_IN));
        progressFrame.addView(progressRefresh);
        progressBar = new ProgressBar(context);
        progressBar.setIndeterminate(true);
        progressFrame.addView(progressBar);
        progressStatus = new TextView(context);
        progressStatus.setTextSize(6);
        progressStatus.setGravity(Gravity.CENTER);
        progressFrame.addView(progressStatus, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        int p24 = ThemeUtils.dp2px(getContext(), 24);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(p24, p24);
        lp.gravity = Gravity.CENTER;
        toolbar.addView(progressFrame, 0, lp);
        progressBar.setVisibility(View.GONE);
        progressRefresh.setVisibility(View.VISIBLE);
        progressRefresh.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                crawlStart = System.currentTimeMillis();
                if (crawlThread == null) {
                    for (String key : crawls.keySet()) {
                        State next = crawls.get(key);
                        next.last = 0;
                    }
                    crawlsTopIndex = 0;
                    crawlStart();
                }
            }
        });

        Map<String, String> crawls = engine.getMap("crawls");
        for (String key : crawls.keySet()) {
            State s = this.crawls.get(key);
            if (s == null)
                s = new State();
            s.name = key;
            s.url = crawls.get(key);
            s.s = engine_crawl;
            this.crawls.put(key, s);
        }
        for (String key : new TreeSet<>(this.crawls.keySet())) { // drop old engines
            if (!crawls.containsKey(key))
                this.crawls.remove(key);
        }
        // load 'crawl_top's
        for (String key : engine.keySet()) {
            if (key.startsWith("crawl_")) {
                Map<String, String> crawl = engine.getMap(key);
                String get = crawl.get("get");
                Map<String, String> tops = engine.getMap(get);
                for (String k : tops.keySet()) {
                    String url = tops.get(k);
                    State s = new State();
                    s.url = url;
                    s.s = crawl;
                    this.crawlsTop.add(s);
                }
            }
        }

        progressUpdate();

        crawlStart();
    }

    @Override
    void openDefaultInstall() {
    }

    @Override
    public void remove(HeaderRecyclerView list) {
        super.remove(list);
        crawlStop();
    }

    State getNextState() {
        State s = null;
        long last = Long.MAX_VALUE;
        long now = System.currentTimeMillis();
        for (String key : crawls.keySet()) {
            State next = crawls.get(key);
            if (next.end >= CRAWL_END) { // have we tried end few times? seems like real end
                if (next.last + REFRESH_CRAWL > now) {
                    continue;
                } else {
                    if (next.next == null) { // start fresh, reset page counter
                        next.end = 0;
                        next.page = 0;
                    }
                }
            }
            if (next.last < last) {
                s = next;
                last = next.last;
            }
        }
        return s;
    }

    State getLast() {
        State s = null;
        long last = Long.MIN_VALUE;
        for (String key : crawls.keySet()) {
            State next = crawls.get(key);
            if (next.last > last) {
                s = next;
                last = next.last;
            }
        }
        return s;
    }

    void crawlStart() {
        crawlStart = System.currentTimeMillis();
        crawlNextThread();
    }

    void crawlNextThread() {
        Log.d(TAG, "crawls start");

        State s = getNextState();

        if (crawlThread != null)
            crawlStop();

        if (!Storage.connectionsAllowed(context) || error != null || message.size() >= 3) {
            crawlDelay();
            return;
        }

        if (s != null) { // we have another url to check
            crawlsTopIndex = 0;
            final State ss = s;
            crawlThread = new Thread("Crawl Get Thread") {
                @Override
                public void run() {
                    try {
                        crawlLoad(ss);
                    } catch (RuntimeException e) {
                        Post(e);
                    }
                    if (Thread.currentThread().isInterrupted())
                        return;
                    crawlDelay();
                }
            };
        } else { // no next url, end?
            if (crawlsTopIndex < crawlsTop.size()) {
                s = crawlsTop.get(crawlsTopIndex);
                final State t = s;
                crawlThread = new Thread("Crawl Tops Thread") {
                    @Override
                    public void run() {
                        try {
                            crawlTopsLoad(t);
                        } catch (RuntimeException e) {
                            Post(e);
                        }
                        if (isInterrupted())
                            return;
                        crawlsTopIndex++;
                        crawlDelay();
                    }
                };
            } else {
                if (crawlDateStart < crawlStart)
                    crawlDateStart = System.currentTimeMillis();
                final Map<String, String> top = engine.getMap("top");
                String update = top.get("update"); // "details"
                Map<String, String> ss = engine.getMap(update);
                if (engine_crawl.get("date") == null && ss.get("date") != null && db.dateNullCount(engine.getName(), crawlDateStart) > 0) { // we need to download date to get proper sorting
                    main.getEngines().save();
                    s = new State();
                    final State ps = s;
                    final Runnable p = new Runnable() {
                        @Override
                        public void run() {
                            ps.page = (int) db.dateNullCount(engine.getName(), crawlDateStart);
                        }
                    };
                    final Runnable pp = new Runnable() {
                        @Override
                        public void run() {
                            p.run();
                            progressUpdate(ps);
                        }
                    };
                    crawlThread = new Thread("Crawl Dates Thread") {
                        @Override
                        public void run() {
                            try {
                                final LimitThreadPool l = new LimitThreadPool(3);
                                Cursor c = db.getDateNull(engine.getName(), crawlDateStart);
                                if (c != null) {
                                    for (int i = 0; i < 25 && c.moveToNext(); i++) {
                                        final SearchItem item = db.getSearchItem(top, c);
                                        l.blockExecute(new Runnable() {
                                            @Override
                                            public void run() {
                                                try {
                                                    Log.d(TAG, "date loaded: " + item.title);
                                                    detailsLoad(crawlHttp, item);
                                                    db.updateCrawl(item.id, item); // update db.last
                                                    handler.post(pp);
                                                } catch (Exception e) {
                                                    Post(e);
                                                    l.interrupt();
                                                }
                                            }
                                        });
                                        Thread.sleep(SLEEP_PRIORITY);
                                    }
                                    c.close();
                                }
                                l.waitUntilTermination();
                            } catch (InterruptedException e) {
                                return;
                            } catch (RuntimeException e) {
                                Post(e);
                            }
                            if (isInterrupted())
                                return;
                            crawlDelay();
                        }
                    };
                    p.run();
                } else { // all jobs done, save state
                    Log.d(TAG, "crawls done");
                    main.getEngines().save();
                    if (getItemCount() == 0)
                        openDefault(); // open default tab if current view is empty
                    return;
                }
            }
        }

        progressBar.setVisibility(View.VISIBLE);
        progressRefresh.setVisibility(View.GONE);
        progressUpdate(s);

        crawlThread.start();
    }

    @Override
    public String save() {
        try {
            String state = super.save();
            JSONObject json = new JSONObject();
            json.put("state", state);
            Map<String, String> map = new TreeMap<>();
            for (String k : crawls.keySet()) {
                State s = crawls.get(k);
                map.put(k, s.save().toString());
            }
            json.put("crawls", WebViewCustom.toJSON(map));
            return json.toString();
        } catch (JSONException e) {
            throw new RuntimeException(e);
        }
    }

    @Override
    public void load(String state) {
        try {
            JSONObject json = new JSONObject(state);
            JSONObject cc = json.optJSONObject("crawls");
            if (cc != null) {
                Map<String, Object> c = WebViewCustom.toMap(cc);
                for (String k : c.keySet()) {
                    String ss = (String) c.get(k);
                    State s = crawls.get(k);
                    if (s == null)
                        s = new State();
                    s.load(ss);
                    crawls.put(k, s);
                }
            }
            String s = json.getString("state");
            super.load(s);
        } catch (JSONException e) {
            throw new RuntimeException(e);
        }
    }

    void crawlLoad(final State state) {
        String url = state.next;
        if (url == null || url.isEmpty())
            url = state.url;
        Log.d(TAG, "crawl start (" + state.name + ") " + url);
        HttpClient.DownloadResponse html = null;
        if (state.s.containsKey("get")) {
            html = crawlHttp.getResponse(null, url);
            html.download();
            if (html.getError() != null)
                throw new RuntimeException(html.getError());
        }
        if (html != null)
            crawlHtml(state, url, html);
    }

    void crawlHtml(final State state, final String url, final HttpClient.DownloadResponse html) {
        final String js = state.s.get("details_js");
        final String js_post = state.s.get("details_js_post");
        if (js != null || js_post != null) {
            final Object lock = new Object();
            final ArrayList<WebViewCustom> ww = new ArrayList<>();
            Runnable request = new Runnable() {
                @Override
                public void run() {
                    WebViewCustom web = inject(crawlHttp, url, html, js, js_post, new Inject() {
                        @JavascriptInterface
                        public void result(final String html) {
                            super.result(html);
                            crawlList(state, url, html);
                            synchronized (lock) {
                                lock.notifyAll();
                            }
                        }

                        @JavascriptInterface
                        public String json() {
                            return super.json();
                        }
                    });
                    ww.add(web);
                }
            };
            handler.post(request); // web must run on UI thread
            synchronized (lock) {
                try {
                    lock.wait();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            request = new Runnable() {
                @Override
                public void run() {
                    for (WebViewCustom w : ww)
                        w.destroy();
                }
            };
            handler.post(request); // web must run on UI thread
        } else {
            crawlList(state, url, html.getHtml());
        }
    }

    void crawlList(final State state, String url, String html) {
        String select = state.s.get("list");

        Document doc = Jsoup.parse(html);
        Elements list = doc.select(select);
        int endDups = 0;
        for (int i = 0; i < list.size(); i++) {
            long id;
            SearchItem item = new SearchItem(state.s, url, list.get(i).outerHtml());
            if (item.isEmpty())
                continue;
            Cursor c = db.exist(engine.getName(), item);
            if (c != null) { // exists?
                Log.d(TAG, "item " + item.title);
                id = getLong(c, CrawlEntry._ID);
                while (c.moveToNext()) { // go to next and remove the reset, remove dups
                    long dup = getLong(c, CrawlEntry._ID);
                    db.dropDup(dup);
                }
                c.close();
                if (state.endPage > 0) // updating?
                    endDups++; // inc dup index
                db.updateCrawl(id, item);
            } else { // new item to add
                Log.d(TAG, "new item " + item.title);
                endDups = 0; // reset dups, we need seq of dups to stop refreshing
                id = db.addCrawl(engine.getName(), item);
                String s = item.title.toLowerCase(EN);
                db.addWord(engine.getName(), s, id);
            }
            if (endDups >= list.size() || endDups > CRAWL_DUPS) { // all items are dups, stop. or dups more 20 for single refresh page
                Log.d(TAG, "crawl (" + state.name + ") done (due to dups) " + url);
                state.end += CRAWL_END; // stop trying due to dups
                state.next = null;
                state.last = System.currentTimeMillis();
                return;
            }
            handler.post(new Runnable() {
                @Override
                public void run() {
                    progressUpdate(state);
                }
            });
            try { // make thread 'sleep' priority
                Thread.sleep(SLEEP_PRIORITY);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }

        String next = matcherUrl(url, html, state.s.get("next"), null);

        if (next != null && url.equals(next))
            next = null;

        if (next == null) {
            if (state.endPage != 0) { // if so, then we unable to read current page
                Log.d(TAG, "crawl (" + state.name + ") retry " + url);
                state.end++; // try same page again
            } else {
                Log.d(TAG, "crawl (" + state.name + ") done " + url);
                state.end++; // keep current next, try same page again
                state.endPage = state.page;
            }
        } else {
            Log.d(TAG, "crawl (" + state.name + ") next " + next);
            state.next = next;
            state.page++;
            if (state.page > state.endPage) {
                state.end = 0;
                state.endPage = 0;
            }
        }

        state.last = System.currentTimeMillis();
    }

    void crawlTopsLoad(State s) {
        HttpClient.DownloadResponse html = null;
        if (s.s.containsKey("get")) {
            html = crawlHttp.getResponse(null, s.url);
            html.download();
        }
        if (html != null) {
            crawlTopsHtml(s.s, s.url, html);
            return;
        }
    }

    void crawlTopsHtml(Map<String, String> s, String url, final HttpClient.DownloadResponse html) {
        crawlTops(s, url, html.getHtml());
    }

    void crawlTops(final Map<String, String> s, String url, String html) {
        String select = s.get("list");

        String max = s.get("max");
        Integer m = null;
        if (max != null && !max.isEmpty())
            m = Integer.valueOf(max);

        Document doc = Jsoup.parse(html);
        Elements list = doc.select(select);
        for (int i = 0; i < list.size(); i++) {
            SearchItem item = new SearchItem(s, url, list.get(i).outerHtml());
            if (item.isEmpty())
                continue;
            Cursor c = db.exist(engine.getName(), item);
            if (c != null) {
                long id = getLong(c, CrawlEntry._ID);
                while (c.moveToNext()) { // remove dups
                    long dup = getLong(c, CrawlEntry._ID);
                    db.dropDup(dup);
                }
                c.close();
                db.updateCrawl(id, item);
            }
            if (m != null && i >= m)
                break;
            Log.d(TAG, "update " + item.title);
            handler.post(new Runnable() {
                @Override
                public void run() {
                    progressUpdate();
                }
            });
            try { // make thread low priority
                Thread.sleep(SLEEP_PRIORITY);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    public void crawlStop() {
        if (crawlThread != null) {
            crawlThread.interrupt();
            crawlThread = null;
        }
        requestCancel(crawlHttp.getRequest());
        if (progressFrame != null) { // stop after remove();
            progressBar.setVisibility(View.GONE);
            progressRefresh.setVisibility(View.VISIBLE);
        }
        handler.removeCallbacks(crawlNext);
    }

    @Override
    public void close() {
        super.close();
        crawlStop();
        db.close();
    }

    @Override
    public void search(final Map<String, String> s, final String search, final Runnable done) {
        String select = gridUpdate(s);
        if (select.equals("crawl")) {
            final String url = s.get("get");
            handler.post(new Runnable() {
                @Override
                public void run() {
                    gridUpdate();
                    searchCrawl(s, search, url, done);
                }
            });
        } else {
            super.search(s, search, done);
        }
    }

    @Override
    public void delete() {
        super.delete();
    }

    void progressUpdate() {
        State s = getLast();
        progressUpdate(s);
    }

    void progressUpdate(State s) {
        progressStatus.setText("" + s.page + "\n" + db.count(engine.getName()));
    }

    void crawlDelay() {
        handler.removeCallbacks(crawlNext);
        handler.postDelayed(crawlNext, CRAWL_DELAY);
    }

    @Override
    public void onSharedPreferenceChanged(SharedPreferences sharedPreferences, String key) {
        super.onSharedPreferenceChanged(sharedPreferences, key);
        crawlHttp.update(context);
    }

    @Override
    void detailsList(SearchItem item, Map<String, String> s, String url, String html) {
        super.detailsList(item, s, url, html);
        db.updateCrawl(item.id, item);
    }

    @Override
    void updateFooterButtons() {
        super.updateFooterButtons();
        if (engine_favs != null && engine_favs != nextSearch) { // do not update favs tab
            long c;
            if (nextText == null) {
                c = db.count(engine.getName());
            } else {
                c = db.getWordMatchesCount(engine.getName(), nextText);
            }
            TextView add = (TextView) footer_add.findViewById(R.id.search_footer_add_name);
            add.setText(getContext().getString(R.string.footer_add_name, c));
            TextView remove = (TextView) footer_remove.findViewById(R.id.search_footer_remove_name);
            remove.setText(getContext().getString(R.string.footer_remove_name, c));
        }
    }

    @Override
    void footerAdd() {
        if (engine_favs == nextSearch) {
            super.footerAdd();
        } else if (nextText == null) {
            db.favsAllUpdate(engine.getName(), true);
        } else {
            db.favsWordMatchesUpdate(engine.getName(), nextText, true);
        }
        for (SearchItem item : list) {
            item.fav = true;
        }
        updateFavCount();
        notifyDataSetChanged();
        updateFooterButtons();
    }

    @Override
    void footerRemove() {
        if (engine_favs == nextSearch) {
            super.footerRemove();
        } else if (nextText == null) {
            db.favsAllUpdate(engine.getName(), false);
        } else {
            db.favsWordMatchesUpdate(engine.getName(), nextText, false);
        }
        for (SearchItem item : list) {
            item.fav = false;
        }
        updateFavCount();
        notifyDataSetChanged();
        updateFooterButtons();
    }
}

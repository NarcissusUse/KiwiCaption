package nz.kiwi.caption;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteException;
import android.database.sqlite.SQLiteOpenHelper;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

/** App-private text only. Session IDs are never reused, even when a translation finishes late. */
public final class History {
    private static final int SAVE_TXT = 24106;
    private static final int INK = 0xff153e35, SUB = 0xff526a61, GREEN = 0xff007557;
    private static final int PAPER = 0xfffaf9f5, LINE = 0xffdce5de;
    private static final int FILL = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
    private static final Executor READER = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private static final class Store extends SQLiteOpenHelper {
        private static Store instance;
        static synchronized Store get(Context context) {
            if (instance == null) instance = new Store(context.getApplicationContext());
            return instance;
        }
        Store(Context app) {
            super(app, "kiwi-text.db", null, 1);
            setWriteAheadLoggingEnabled(true);
        }
        @Override public void onConfigure(SQLiteDatabase db) {
            db.setForeignKeyConstraintsEnabled(true);
        }
        @Override public void onCreate(SQLiteDatabase db) {
            db.execSQL("CREATE TABLE sessions(id INTEGER PRIMARY KEY AUTOINCREMENT, started INTEGER NOT NULL)");
            db.execSQL("CREATE TABLE lines(sid INTEGER NOT NULL REFERENCES sessions(id) ON DELETE CASCADE," +
                    " pos INTEGER NOT NULL, en TEXT NOT NULL, zh TEXT NOT NULL," +
                    " favorite INTEGER NOT NULL DEFAULT 0, revision INTEGER NOT NULL DEFAULT 0," +
                    " PRIMARY KEY(sid,pos))");
            db.execSQL("CREATE INDEX idx_favorites ON lines(sid,pos) WHERE favorite=1");
        }
        @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
            throw new IllegalStateException("Unknown history version");
        }
    }

    private final Activity activity;
    private final Store store;
    private final BiConsumer<String, Consumer<String>> translate;
    private final IntConsumer onCurrentLineChanged;
    private Runnable onCurrentDeleted = () -> {};
    private Browser browser;
    private long started, current, exportSession;
    private int next;
    private boolean live, storageWarning;

    public History(Activity activity, BiConsumer<String, Consumer<String>> translate,
                   IntConsumer onCurrentLineChanged) {
        this.activity = activity;
        this.translate = translate;
        this.onCurrentLineChanged = onCurrentLineChanged;
        store = Store.get(activity);
    }

    public void setOnCurrentDeleted(Runnable callback) { onCurrentDeleted = callback; }

    public void begin() {
        live = true;
        started = System.currentTimeMillis();
        current = 0;
        next = 0;
        storageWarning = false;
    }

    public void end() {
        live = false;
        refresh();
    }

    public void append(String en, String zh) {
        int index = next++;
        try {
            SQLiteDatabase db = store.getWritableDatabase();
            // Do not create an empty session just because the user opened the microphone.
            if (current == 0) {
                ContentValues session = new ContentValues();
                session.put("started", started);
                current = db.insertOrThrow("sessions", null, session);
            }
            ContentValues row = new ContentValues();
            row.put("sid", current);
            row.put("pos", index);
            row.put("en", safe(en));
            row.put("zh", safe(zh));
            db.insertOrThrow("lines", null, row);
            refresh();
        } catch (SQLiteException failure) { storageError(); }
    }

    public void translated(int index, String en, String zh) {
        if (current == 0 || safe(zh).isEmpty()) return;
        try {
            // A manual edit supersedes any recognizer translation, even after editing back.
            if (setTranslation(current, index, en, zh, 0)) refresh();
        } catch (SQLiteException failure) { storageError(); }
    }

    private boolean setTranslation(long id, int pos, String en, String zh, int revision) {
        ContentValues change = new ContentValues();
        change.put("zh", zh);
        return store.getWritableDatabase().update("lines", change,
                "sid=? AND pos=? AND en=? AND revision=?", args(id, pos, en, revision)) == 1;
    }

    public String english(int index) { return field(index, 0); }
    public String chinese(int index) { return field(index, 1); }

    private String field(int index, int column) {
        if (current == 0) return "";
        try (Cursor c = store.getReadableDatabase().rawQuery(
                "SELECT en,zh FROM lines WHERE sid=? AND pos=?", args(current, index))) {
            return c.moveToFirst() ? c.getString(column) : "";
        } catch (SQLiteException failure) {
            storageError();
            return "";
        }
    }

    public void show() {
        if (browser != null || gone()) return;
        browser = new Browser();
        browser.open();
    }

    public void edit(int index) { edit(current, index); }

    private void edit(long id, int pos) {
        if (id == 0 || gone()) return;
        try (Cursor row = store.getReadableDatabase().rawQuery(
                "SELECT en,zh,favorite,revision FROM lines WHERE sid=? AND pos=?", args(id,pos))) {
            if (!row.moveToFirst()) return;
            String original = row.getString(0), chinese = row.getString(1);
            boolean starred = row.getInt(2) != 0;
            int revision = row.getInt(3) + 1;
            LinearLayout content = column();
            content.setPadding(dp(22), dp(12), dp(22), dp(4));
            EditText source = new EditText(activity);
            source.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE |
                    InputType.TYPE_TEXT_FLAG_CAP_SENTENCES | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            source.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
            source.setTextColor(INK);
            source.setTextSize(17);
            source.setMaxLines(5);
            source.setFilters(new InputFilter[]{new InputFilter.LengthFilter(Math.max(500, original.length()))});
            source.setText(original);
            source.setHint("英文原文");
            source.setSelection(original.length());
            content.addView(source, FILL, WRAP);
            TextView target = text(chinese.isEmpty() ? "暂无译文" : chinese, 17, SUB, false);
            target.setTextIsSelectable(true);
            target.setPadding(dp(5), dp(10), dp(5), dp(4));
            content.addView(target, FILL, WRAP);
            android.widget.ScrollView scroll = new android.widget.ScrollView(activity);
            scroll.addView(content);
            AlertDialog dialog = new AlertDialog.Builder(activity)
                    .setTitle("编辑原文").setView(scroll)
                    .setNeutralButton(starred ? "取消收藏" : "收藏", null)
                    .setNegativeButton("关闭", null)
                    .setPositiveButton("保存并重译", null).create();
            dialog.show();
            Button star = dialog.getButton(AlertDialog.BUTTON_NEUTRAL);
            star.setSelected(starred);
            star.setOnClickListener(v -> {
                boolean enable = !star.isSelected();
                ContentValues change = new ContentValues();
                change.put("favorite", enable ? 1 : 0);
                try {
                    if (store.getWritableDatabase().update("lines", change,
                            "sid=? AND pos=?", args(id,pos)) == 1) {
                        star.setSelected(enable);
                        star.setText(enable ? "取消收藏" : "收藏");
                        refresh();
                    }
                } catch (SQLiteException failure) { storageError(); }
            });
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                String en = source.getText().toString().trim();
                if (en.isEmpty()) { source.setError("请输入英文"); return; }
                ContentValues change = new ContentValues();
                change.put("en", en);
                change.put("revision", revision);
                if (!original.equals(en)) change.put("zh", "");
                try {
                    if (store.getWritableDatabase().update("lines", change,
                            "sid=? AND pos=?", args(id,pos)) == 0) { dialog.dismiss(); return; }
                } catch (SQLiteException failure) { storageError(); return; }
                dialog.dismiss();
                edited(id, pos);
                translate.accept(en, result -> MAIN.post(() -> {
                    if (safe(result).trim().isEmpty()) {
                        toast("暂时无法翻译，请稍后点按原文重试");
                        return;
                    }
                    try {
                        if (setTranslation(id, pos, en, result.trim(), revision)) edited(id, pos);
                    } catch (SQLiteException failure) { storageError(); }
                }));
            });
        } catch (SQLiteException failure) { storageError(); }
    }

    private void edited(long id, int pos) {
        if (gone()) return;
        refresh();
        if (current == id) onCurrentLineChanged.accept(pos);
    }

    private void refresh() {
        if (browser != null) browser.schedule(100);
    }

    private void remove(long id, Browser owner) {
        if (id == current && live) { toast("请先停止聆听，再删除本次会话"); return; }
        new AlertDialog.Builder(activity).setTitle("删除这次会话？")
                .setMessage("会话中的原文、译文和收藏都会从本机删除，无法恢复。")
                .setNegativeButton("取消", null).setPositiveButton("删除", (dialog, which) -> {
                    if (id == current && live) return;
                    try {
                        store.getWritableDatabase().delete("sessions", "id=?", args(id));
                        if (id == current) {
                            current = 0;
                            next = 0;
                            onCurrentDeleted.run();
                        }
                        owner.sessions();
                    } catch (SQLiteException failure) { storageError(); }
                }).show();
    }

    private static final class Item {
        final long id, time;
        final int pos, count;
        final String en, zh;
        final boolean favorite;
        Item(Cursor row) {
            id = row.getLong(0); time = row.getLong(1); pos = row.getInt(2);
            en = row.getString(3); zh = row.getString(4); favorite = row.getInt(5) != 0;
            count = row.getInt(6);
        }
    }

    // Search runs off the audio/UI thread. instr() treats user-supplied % and _ literally.
    private ArrayList<Item> load(long id, String query, boolean favorites) {
        ArrayList<Item> result = new ArrayList<>();
        boolean grouped = id == 0 && query.isEmpty() && !favorites;
        String sql = "SELECT s.id,s.started,l.pos,l.en,l.zh,l.favorite," +
                (grouped ? "(SELECT count(*) FROM lines WHERE sid=s.id)" : "0") +
                " FROM sessions s JOIN lines l ON s.id=l.sid WHERE 1=1";
        ArrayList<String> values = new ArrayList<>();
        if (grouped) sql += " AND l.pos=(SELECT min(pos) FROM lines WHERE sid=s.id)";
        if (id != 0) { sql += " AND s.id=?"; values.add(Long.toString(id)); }
        if (favorites) sql += " AND l.favorite=1";
        if (!query.isEmpty()) {
            sql += " AND (instr(lower(l.en),lower(?))>0 OR instr(l.zh,?)>0)";
            values.add(query); values.add(query);
        }
        sql += " ORDER BY s.id DESC,l.pos";
        try (Cursor c = store.getReadableDatabase().rawQuery(sql, values.toArray(new String[0]))) {
            while (c.moveToNext()) result.add(new Item(c));
        }
        return result;
    }

    private final class Browser {
        final Dialog dialog = new Dialog(activity);
        final TextView title = text("历史记录", 21, INK, true);
        final TextView blank = text("正在读取…", 15, SUB, false);
        final EditText query = new EditText(activity);
        final CheckBox favorites = new CheckBox(activity);
        final ListView list = new ListView(activity);
        final LinearLayout footer = row();
        final Button close = button("关闭", GREEN);
        final Items items = new Items();
        final Runnable read = this::fetch;
        long id;
        int generation;

        void open() {
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
            LinearLayout body = column();
            GradientDrawable background = new GradientDrawable();
            background.setColor(PAPER);
            background.setCornerRadius(dp(22));
            body.setBackground(background);
            body.setPadding(dp(16),dp(10),dp(16),dp(10));
            LinearLayout top = row();
            title.setPadding(dp(4),0,0,0);
            title.setMaxLines(2);
            top.addView(title, new LinearLayout.LayoutParams(0, WRAP, 1));
            close.setOnClickListener(v -> {
                if (id == 0) dialog.dismiss();
                else sessions();
            });
            top.addView(close);
            body.addView(top, FILL, WRAP);
            LinearLayout search = row();
            query.setSingleLine();
            query.setHint("搜索英文或中文");
            query.setTextColor(INK);
            query.setHintTextColor(SUB);
            query.setTextSize(15);
            query.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH |
                    android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
            query.setOnEditorActionListener((v, action, event) -> {
                hideKeyboard();
                return true;
            });
            query.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s,int a,int b,int c) {}
                @Override public void onTextChanged(CharSequence s,int a,int b,int c) {}
                @Override public void afterTextChanged(Editable text) { schedule(170); }
            });
            search.addView(query, new LinearLayout.LayoutParams(0, WRAP, 1));
            favorites.setText("只看收藏");
            favorites.setTextSize(14);
            favorites.setTextColor(GREEN);
            favorites.setOnCheckedChangeListener((v, checked) -> schedule(0));
            search.addView(favorites);
            body.addView(search, FILL, WRAP);
            FrameLayout content = new FrameLayout(activity);
            blank.setGravity(Gravity.CENTER);
            content.addView(blank, FILL, FILL);
            list.setEmptyView(blank);
            list.setDivider(new ColorDrawable(LINE));
            list.setDividerHeight(dp(1));
            list.setAdapter(items);
            list.setOnItemClickListener((parent, v, position, rowId) -> {
                Item item = items.getItem(position);
                hideKeyboard();
                if (item.count > 0) {
                    id = item.id;
                    title.setText(date(item.time));
                    close.setText("返回");
                    footer.setVisibility(View.VISIBLE);
                    reset();
                } else edit(item.id, item.pos);
            });
            content.addView(list, FILL, FILL);
            body.addView(content, new LinearLayout.LayoutParams(FILL, 0, 1));
            Button delete = button("删除会话", 0xff9e3c2f);
            Button export = button("导出整段 TXT", GREEN);
            delete.setOnClickListener(v -> remove(id, this));
            export.setOnClickListener(v -> export(id));
            footer.addView(delete, new LinearLayout.LayoutParams(0, WRAP, 1));
            footer.addView(export, new LinearLayout.LayoutParams(0, WRAP, 1));
            footer.setVisibility(View.GONE);
            body.addView(footer, FILL, WRAP);
            body.setFocusableInTouchMode(true);
            body.requestFocus();
            dialog.setContentView(body);
            dialog.setOnDismissListener(d -> {
                generation++;
                MAIN.removeCallbacks(read);
                if (browser == this) browser = null;
            });
            Window window = dialog.getWindow();
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN |
                    WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
            dialog.show();
            android.util.DisplayMetrics metrics = activity.getResources().getDisplayMetrics();
            window.setLayout(Math.min(dp(610), (int)(metrics.widthPixels*.95f)),
                    (int)(metrics.heightPixels*.85f));
            schedule(0);
        }

        void hideKeyboard() {
            activity.getSystemService(InputMethodManager.class).hideSoftInputFromWindow(
                    query.getWindowToken(), 0);
            query.clearFocus();
        }

        void sessions() {
            id = 0;
            footer.setVisibility(View.GONE);
            title.setText("历史记录");
            close.setText("关闭");
            reset();
        }
        void reset() {
            query.setText("");
            favorites.setChecked(false);
            items.rows.clear();
            items.notifyDataSetChanged();
            blank.setText("正在读取…");
            schedule(0);
        }
        void schedule(int delay) {
            generation++;
            MAIN.removeCallbacks(read);
            MAIN.postDelayed(read, delay);
        }
        void fetch() {
            int version = generation;
            long session = id;
            String q = query.getText().toString().trim();
            boolean starred = favorites.isChecked();
            READER.execute(() -> {
                try {
                    ArrayList<Item> result = load(session, q, starred);
                    MAIN.post(() -> {
                        if (browser != this || version != generation || gone()) return;
                        blank.setText(!q.isEmpty() ? "没有匹配的字幕" : starred ?
                                "点按字幕即可收藏" : "暂无记录，开始聆听后会自动保存文字");
                        items.rows = result;
                        items.notifyDataSetChanged();
                    });
                } catch (SQLiteException failure) {
                    MAIN.post(() -> {
                        if (browser == this && version == generation) blank.setText("暂时无法读取历史记录");
                    });
                }
            });
        }
    }

    private final class Items extends BaseAdapter {
        ArrayList<Item> rows = new ArrayList<>();
        @Override public int getCount() { return rows.size(); }
        @Override public Item getItem(int pos) { return rows.get(pos); }
        @Override public long getItemId(int pos) { return pos; }
        @Override public View getView(int pos, View reuse, ViewGroup parent) {
            LinearLayout layout = (LinearLayout) reuse;
            if (layout == null) {
                layout = column();
                layout.setPadding(dp(5),dp(14),dp(5),dp(14));
                layout.addView(text("",13,GREEN,false),FILL,WRAP);
                TextView en = text("",16,SUB,false);
                en.setPadding(0,dp(6),0,dp(5));
                layout.addView(en,FILL,WRAP);
                layout.addView(text("",17,INK,true),FILL,WRAP);
            }
            Item item = getItem(pos);
            TextView meta = (TextView)layout.getChildAt(0);
            TextView en = (TextView)layout.getChildAt(1);
            TextView zh = (TextView)layout.getChildAt(2);
            boolean session = item.count > 0;
            meta.setText(date(item.time) + (session ? "   ·   " + item.count + " 句   ›" :
                    "   ·   第 " + (item.pos+1) + " 句" + (item.favorite ? "   ★ 已收藏" : "")));
            en.setText(item.en);
            zh.setText(item.zh);
            zh.setVisibility(item.zh.isEmpty() ? View.GONE : View.VISIBLE);
            for (TextView t : new TextView[]{en,zh}) {
                t.setMaxLines(session ? 2 : Integer.MAX_VALUE);
                t.setEllipsize(session ? TextUtils.TruncateAt.END : null);
            }
            return layout;
        }
    }

    private void export(long id) {
        if (id == current && live) {
            toast("请先停止聆听，等待最后一句翻译完成");
            return;
        }
        exportSession = id;
        Intent target = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("text/plain")
                .putExtra(Intent.EXTRA_TITLE, "Kiwi-" + id + ".txt");
        try { activity.startActivityForResult(target, SAVE_TXT); }
        catch (ActivityNotFoundException failure) { toast("未找到系统文件选择器"); }
    }

    public void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode != SAVE_TXT) return;
        long id = exportSession;
        exportSession = 0;
        if (resultCode != Activity.RESULT_OK || data == null || data.getData() == null) return;
        if (id == 0) { toast("请重新选择要导出的会话"); return; }
        Uri target = data.getData();
        READER.execute(() -> {
            try {
                ArrayList<Item> lines = load(id,"",false);
                if (lines.isEmpty()) throw new IOException();
                try (OutputStream stream = activity.getContentResolver().openOutputStream(target, "wt")) {
                    if (stream == null) throw new IOException();
                    try (BufferedWriter out = new BufferedWriter(
                            new OutputStreamWriter(stream, StandardCharsets.UTF_8))) {
                        out.write("听见 Kiwi   " + date(lines.get(0).time) + "\n\n");
                        for (Item item : lines) {
                            out.write(item.en);
                            out.write("\n");
                            out.write(item.zh);
                            out.write("\n\n");
                        }
                    }
                }
                MAIN.post(() -> toast("双语文本已导出"));
            } catch (IOException | RuntimeException failure) {
                MAIN.post(() -> toast("导出失败，请检查可用空间或更换位置"));
            }
        });
    }

    private static String safe(String s) { return s == null ? "" : s; }
    private static String date(long time) {
        return new SimpleDateFormat("yyyy/MM/dd  HH:mm", Locale.ROOT).format(new Date(time));
    }
    private static String[] args(Object... values) {
        String[] result = new String[values.length];
        for (int i=0;i<values.length;i++) result[i] = String.valueOf(values[i]);
        return result;
    }
    private boolean gone() { return activity.isFinishing() || activity.isDestroyed(); }
    private void toast(String text) {
        if (!gone()) Toast.makeText(activity, text, Toast.LENGTH_SHORT).show();
    }
    private void storageError() {
        if (!storageWarning) toast("无法保存或读取历史记录，请检查本机可用空间");
        storageWarning = true;
    }
    private int dp(int n) { return Math.round(activity.getResources().getDisplayMetrics().density*n); }
    private LinearLayout row() {
        LinearLayout result = new LinearLayout(activity);
        result.setGravity(Gravity.CENTER_VERTICAL);
        return result;
    }
    private LinearLayout column() {
        LinearLayout result = new LinearLayout(activity);
        result.setOrientation(LinearLayout.VERTICAL);
        return result;
    }
    private TextView text(String label, int size, int color, boolean bold) {
        TextView t = new TextView(activity);
        t.setText(label);
        t.setTextSize(size);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return t;
    }
    private Button button(String label,int color) {
        Button b = new Button(activity,null,android.R.attr.borderlessButtonStyle);
        b.setText(label);
        b.setTextColor(color);
        b.setAllCaps(false);
        b.setTextSize(15);
        b.setMinimumWidth(dp(56));
        b.setMinWidth(dp(56));
        return b;
    }
}

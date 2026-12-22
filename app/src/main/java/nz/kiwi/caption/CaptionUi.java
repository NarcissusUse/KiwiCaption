package nz.kiwi.caption;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.function.IntConsumer;

/** Main-thread presentation only. No recording, storage or model state lives in these views. */
public final class CaptionUi {
    private static final int PAPER = 0xfffaf9f5, INK = 0xff153e35, GREEN = 0xff007d59;
    private static final int SUB = 0xff536b63, MINT = 0xffe2f1e8, LINE = 0xffdce5de;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
    private static final int FILL = ViewGroup.LayoutParams.MATCH_PARENT;

    private final Activity context;
    private final FrameLayout page;
    private final ListView captions;
    private final ArrayList<Line> lines = new ArrayList<>();
    private final Transcript adapter = new Transcript();
    private final TextView heading, hint, state, clock, actionText, modelLabel;
    private final LinearLayout action, latest;
    private final Symbol actionIcon;
    private final View dot;
    private final Meter meter;
    private Line partial;
    private IntConsumer onLineClick;
    private boolean following = true;
    private boolean listening;
    private final Runnable scrollToLast = () -> showLast();

    public CaptionUi(Activity activity, Runnable onToggle, Runnable onHistory, Runnable onModel) {
        context = activity;
        page = new FrameLayout(activity);
        page.setBackgroundColor(PAPER);
        page.setFitsSystemWindows(true);
        if (Build.VERSION.SDK_INT >= 30) {
            page.setOnApplyWindowInsetsListener((v, insets) -> {
                android.graphics.Insets safe = insets.getInsets(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                v.setPadding(safe.left, safe.top, safe.right, safe.bottom);
                return insets;
            });
        }

        LinearLayout body = column();
        int max = dp(680);
        page.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            int available = r - l - v.getPaddingLeft() - v.getPaddingRight();
            int width = available > max ? max : FILL;
            if (body.getLayoutParams().width != width) {
                body.getLayoutParams().width = width;
                body.requestLayout();
            }
        });
        page.addView(body, new FrameLayout.LayoutParams(FILL, FILL, Gravity.CENTER_HORIZONTAL));
        LinearLayout header = row();
        header.setPadding(dp(21), dp(10), dp(16), dp(4));
        Symbol logo = new Symbol("logo", GREEN);
        header.addView(logo, dp(34), dp(34));
        TextView brand = text("听见 Kiwi", 23, INK, true);
        brand.setPadding(dp(10), 0, 0, 0);
        brand.setSingleLine();
        header.addView(brand, new LinearLayout.LayoutParams(0, WRAP, 1));
        LinearLayout history = row();
        history.setPadding(dp(12), 0, dp(12), 0);
        history.setMinimumHeight(dp(48));
        history.addView(new Symbol("history", INK), dp(21), dp(21));
        TextView historyLabel = text("历史", 14, INK, false);
        historyLabel.setPadding(dp(6), 0, 0, 0);
        history.addView(historyLabel);
        button(history, "查看历史记录", PAPER, onHistory);
        header.addView(history);
        body.addView(header, FILL, WRAP);

        LinearLayout languages = row();
        languages.setPadding(dp(22), 0, dp(14), dp(6));
        languages.addView(text("英语", 14, SUB, false));
        Symbol arrow = new Symbol("arrow", SUB);
        LinearLayout.LayoutParams arrowSize = new LinearLayout.LayoutParams(dp(20), dp(20));
        arrowSize.setMargins(dp(8), 0, dp(8), 0);
        languages.addView(arrow, arrowSize);
        languages.addView(text("简体中文", 14, SUB, false), new LinearLayout.LayoutParams(0, WRAP, 1));
        LinearLayout model = row();
        model.setMinimumHeight(dp(48));
        model.setPadding(dp(8), 0, dp(8), 0);
        model.addView(new Symbol("shield", GREEN), dp(17), dp(17));
        modelLabel = text("", 13, GREEN, false);
        modelLabel.setPadding(dp(4), 0, 0, 0);
        model.addView(modelLabel);
        button(model, "切换离线识别模型", PAPER, onModel);
        languages.addView(model);
        body.addView(languages, FILL, WRAP);
        divider(body);

        FrameLayout stage = new FrameLayout(activity);
        body.addView(stage, new LinearLayout.LayoutParams(FILL, 0, 1));
        // A scrollable empty state remains readable in landscape and at large text sizes.
        ScrollView empty = new ScrollView(activity);
        empty.setFillViewport(true);
        empty.setVerticalScrollBarEnabled(false);
        LinearLayout welcome = column();
        welcome.setGravity(Gravity.CENTER);
        welcome.setPadding(dp(16), dp(8), dp(16), dp(20));
        welcome.addView(new Illustration(), dp(222), dp(163));
        heading = text("", 21, INK, true);
        heading.setGravity(Gravity.CENTER);
        heading.setPadding(0, dp(16), 0, dp(9));
        welcome.addView(heading);
        hint = text("", 14, SUB, false);
        hint.setGravity(Gravity.CENTER);
        hint.setLineSpacing(dp(3), 1f);
        welcome.addView(hint);
        empty.addView(welcome, new FrameLayout.LayoutParams(FILL, WRAP));
        stage.addView(empty, FILL, FILL);

        // ListView recycles older rows even during an hour-long recording.
        captions = new ListView(activity);
        captions.setDivider(null);
        captions.setSelector(ripple(PAPER));
        captions.setOnItemClickListener((parent, view, index, id) -> {
            if (onLineClick != null && index >= 0 && index < lines.size()) onLineClick.accept(index);
        });
        captions.setVerticalScrollBarEnabled(true);
        captions.setPadding(dp(22), dp(4), dp(22), dp(12));
        captions.setClipToPadding(false);
        captions.setEmptyView(empty);
        captions.setAdapter(adapter);
        stage.addView(captions, FILL, FILL);
        latest = row();
        latest.setPadding(dp(15), dp(8), dp(15), dp(8));
        latest.setMinimumHeight(dp(44));
        latest.addView(new Symbol("down", GREEN), dp(19), dp(19));
        latest.addView(text(" 回到最新", 14, GREEN, true));
        latest.setElevation(dp(3));
        button(latest, "回到最新字幕", MINT, () -> {
            following = true;
            showLast();
        });
        latest.setVisibility(View.GONE);
        FrameLayout.LayoutParams place = new FrameLayout.LayoutParams(WRAP, WRAP,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        place.bottomMargin = dp(14);
        stage.addView(latest, place);
        captions.setOnScrollListener(new AbsListView.OnScrollListener() {
            private boolean userScrolling;
            @Override public void onScrollStateChanged(AbsListView v, int state) {
                if (state == SCROLL_STATE_TOUCH_SCROLL) {
                    userScrolling = true;
                    following = false;
                    captions.removeCallbacks(scrollToLast);
                } else if (state == SCROLL_STATE_IDLE && userScrolling) {
                    userScrolling = false;
                    following = atEnd();
                    if (following) showLast();
                    else latest.setVisibility(View.VISIBLE);
                }
            }
            @Override public void onScroll(AbsListView v, int first, int visible, int count) {
                if (userScrolling) latest.setVisibility(atEnd() ? View.GONE : View.VISIBLE);
            }
        });

        divider(body);
        LinearLayout controls = column();
        controls.setPadding(dp(20), dp(13), dp(20), dp(18));
        LinearLayout info = row();
        dot = new View(activity);
        info.addView(dot, dp(8), dp(8));
        state = text("", 14, SUB, false);
        state.setPadding(dp(8), 0, dp(8), 0);
        state.setMaxLines(3);
        state.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(state, new LinearLayout.LayoutParams(0, WRAP, 1));
        meter = new Meter();
        info.addView(meter, dp(66), dp(27));
        clock = text("00:00", 15, INK, false);
        clock.setTypeface(Typeface.MONOSPACE);
        clock.setPadding(dp(12), 0, 0, 0);
        clock.setSingleLine();
        info.addView(clock);
        controls.addView(info, FILL, WRAP);
        action = row();
        action.setGravity(Gravity.CENTER);
        action.setMinimumHeight(dp(58));
        action.setPadding(dp(12), dp(10), dp(12), dp(10));
        actionIcon = new Symbol("mic", 0xffffffff);
        action.addView(actionIcon, dp(25), dp(25));
        actionText = text("", 18, 0xffffffff, true);
        actionText.setPadding(dp(10), 0, 0, 0);
        action.addView(actionText);
        button(action, "开始聆听", GREEN, onToggle);
        LinearLayout.LayoutParams actionSize = new LinearLayout.LayoutParams(FILL, WRAP);
        actionSize.topMargin = dp(11);
        controls.addView(action, actionSize);
        body.addView(controls, FILL, WRAP);
        page.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (r - l == or - ol && b - t == ob - ot) return;
            boolean compact = b - t - v.getPaddingTop() - v.getPaddingBottom() < dp(495);
            languages.setVisibility(compact ? View.GONE : View.VISIBLE);
            welcome.getChildAt(0).setVisibility(compact ? View.GONE : View.VISIBLE);
            controls.setPadding(dp(20), dp(compact ? 4 : 13), dp(20), dp(compact ? 6 : 18));
            action.setMinimumHeight(dp(compact ? 48 : 58));
            if (following) {
                captions.removeCallbacks(scrollToLast);
                captions.post(scrollToLast);
            }
        });
        status("准备中", false, false);
    }

    public View root() { return page; }

    public void status(String label, boolean running, boolean enabled) {
        listening = running;
        state.setText(label);
        dot.setBackground(round(!enabled ? 0xff91a69d : running ? 0xff00ad76 : GREEN));
        action.setEnabled(enabled);
        action.setAlpha(enabled ? 1f : .59f);
        action.setBackground(ripple(running ? INK : GREEN));
        actionIcon.kind = running ? "stop" : "mic";
        actionIcon.invalidate();
        actionText.setText(running ? "停止聆听" : "开始聆听");
        action.setContentDescription(actionText.getText());
        heading.setText(running ? "正在聆听" : "听见身边的英语");
        hint.setText(running ? "绿色译文为预览，定稿后自动保存" : "点击「开始聆听」，实时查看英文和中文译文");
        if (!running) meter.reset();
    }

    /** Model download and loading states: custom button, icon and welcome text. */
    public void setup(String label, String button, String icon, String title, String detail, boolean enabled) {
        status(label, false, enabled);
        actionIcon.kind = icon;
        actionIcon.invalidate();
        actionText.setText(button);
        action.setContentDescription(button);
        heading.setText(title);
        hint.setText(detail);
    }

    void model(String version) {
        modelLabel.setText("离线模型 · " + version + " ▾");
        ((View) modelLabel.getParent()).setContentDescription("切换离线模型，当前 Parakeet " + version);
    }

    public void timer(String elapsed) { clock.setText(elapsed); }

    public void level(float normalized) {
        if (listening) meter.push(Math.min(1f, Math.max(0f, normalized)));
    }

    public void draft(String en, String zh) {
        Line next = new Line(en, zh);
        if (next.empty()) next = null;
        if (next == null && partial == null) return;
        if (next != null && partial != null && next.en.equals(partial.en) && next.zh.equals(partial.zh)) return;
        partial = next;
        refresh();
    }

    public void commit(String en, String zh) {
        Line ready = new Line(en, zh);
        partial = null;
        if (!ready.empty()) lines.add(ready);
        refresh();
    }

    /** Zero-based index among committed rows, independent of the pending draft. */
    public void update(int index, String en, String zh) {
        if (index < 0 || index >= lines.size()) return;
        lines.set(index, new Line(en, zh));
        refresh();
    }

    public void setOnLineClick(IntConsumer listener) {
        onLineClick = listener;
        refresh();
    }

    public void clear() {
        lines.clear();
        partial = null;
        following = true;
        latest.setVisibility(View.GONE);
        refresh();
    }

    private void refresh() {
        adapter.notifyDataSetChanged();
        if (following) {
            captions.removeCallbacks(scrollToLast);
            captions.post(scrollToLast);
        }
    }

    private boolean atEnd() {
        int count = captions.getChildCount();
        return count == 0 || (captions.getLastVisiblePosition() == adapter.getCount() - 1 &&
                captions.getChildAt(count - 1).getBottom() <= captions.getHeight() + dp(8));
    }

    private void showLast() {
        if (!following) return;
        latest.setVisibility(View.GONE);
        int last = adapter.getCount() - 1;
        if (last >= 0) captions.setSelection(last);
    }

    private static final class Line {
        final String en, zh;
        Line(String en, String zh) {
            this.en = en == null ? "" : en.trim();
            this.zh = zh == null ? "" : zh.trim();
        }
        boolean empty() { return en.isEmpty() && zh.isEmpty(); }
    }

    private final class Transcript extends BaseAdapter {
        @Override public int getCount() { return lines.size() + (partial == null ? 0 : 1); }
        @Override public Line getItem(int i) { return i < lines.size() ? lines.get(i) : partial; }
        @Override public long getItemId(int i) { return i; }
        @Override public boolean areAllItemsEnabled() { return false; }
        @Override public boolean isEnabled(int pos) { return onLineClick != null && pos < lines.size(); }
        @Override public View getView(int i, View reusable, ViewGroup group) {
            Entry view = reusable == null ? new Entry() : (Entry) reusable;
            view.bind(getItem(i), i == lines.size(), i > 0);
            return view;
        }
    }

    private final class Entry extends LinearLayout {
        final View separator;
        final TextView badge, en, zh;
        Entry() {
            super(context);
            setOrientation(VERTICAL);
            separator = new View(context);
            separator.setBackgroundColor(LINE);
            addView(separator, FILL, dp(1));
            badge = text("识别中", 12, GREEN, true);
            badge.setPadding(dp(8), dp(3), dp(8), dp(3));
            badge.setBackground(round(MINT));
            LinearLayout.LayoutParams badgeSize = new LinearLayout.LayoutParams(WRAP, WRAP);
            badgeSize.topMargin = dp(15);
            addView(badge, badgeSize);
            en = text("", 18, SUB, false);
            en.setLineSpacing(dp(3), 1f);
            en.setTextDirection(View.TEXT_DIRECTION_LTR);
            addView(en, FILL, WRAP);
            zh = text("", 21, INK, true);
            zh.setLineSpacing(dp(4), 1f);
            zh.setPadding(0, dp(7), 0, 0);
            addView(zh, FILL, WRAP);
            setPadding(0, 0, 0, dp(17));
        }
        void bind(Line line, boolean draft, boolean separated) {
            separator.setVisibility(separated ? VISIBLE : GONE);
            badge.setVisibility(draft ? VISIBLE : GONE);
            if (draft) badge.setText(line.zh.isEmpty() ? "识别中" : "预览 · 可能修订");
            en.setPadding(0, dp(draft ? 9 : 16), 0, 0);
            en.setText(line.en);
            zh.setText(line.zh);
            zh.setVisibility(line.zh.isEmpty() ? GONE : VISIBLE);
            zh.setTextColor(draft ? GREEN : INK);
        }
    }

    private int dp(int n) { return Math.round(n * context.getResources().getDisplayMetrics().density); }
    private LinearLayout row() {
        LinearLayout v = new LinearLayout(context);
        v.setGravity(Gravity.CENTER_VERTICAL);
        return v;
    }
    private LinearLayout column() {
        LinearLayout v = new LinearLayout(context);
        v.setOrientation(LinearLayout.VERTICAL);
        return v;
    }
    private void divider(LinearLayout parent) {
        View rule = new View(context);
        rule.setBackgroundColor(LINE);
        parent.addView(rule, FILL, dp(1));
    }
    private TextView text(String s, int size, int color, boolean bold) {
        TextView t = new TextView(context);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setIncludeFontPadding(false);
        if (bold) t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return t;
    }
    private GradientDrawable round(int color) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(40));
        return shape;
    }
    private RippleDrawable ripple(int color) {
        return new RippleDrawable(ColorStateList.valueOf(0x29119e74), round(color), null);
    }
    private void button(View v, String label, int color, Runnable listener) {
        v.setBackground(ripple(color));
        v.setFocusable(true);
        v.setContentDescription(label);
        v.setOnClickListener(ignored -> listener.run());
    }

    private final class Meter extends View {
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final float[] bars = new float[15];
        Meter() {
            super(context);
            paint.setStrokeCap(Paint.Cap.ROUND);
        }
        void push(float value) {
            System.arraycopy(bars, 1, bars, 0, bars.length - 1);
            bars[bars.length - 1] = value;
            invalidate();
        }
        void reset() {
            java.util.Arrays.fill(bars, 0);
            invalidate();
        }
        @Override protected void onDraw(Canvas c) {
            float dx = (float) getWidth() / bars.length, mid = getHeight() / 2f;
            paint.setStrokeWidth(dx * .53f);
            paint.setColor(listening ? GREEN : 0xffafc3b9);
            for (int i = 0; i < bars.length; i++) {
                float x = (i + .5f) * dx, amp = mid * (.09f + .78f * bars[i]);
                c.drawLine(x, mid - amp, x, mid + amp, paint);
            }
        }
    }

    private final class Symbol extends View {
        String kind;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        Symbol(String type, int color) {
            super(context);
            kind = type;
            p.setColor(color);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
            p.setStrokeWidth(1.85f);
        }
        @Override protected void onDraw(Canvas c) {
            c.scale(getWidth()/24f, getHeight()/24f);
            p.setStyle(Paint.Style.STROKE);
            path.rewind();
            switch (kind) {
                case "logo":
                    fillLogo(c);
                    break;
                case "history":
                    c.drawArc(3,3,21,21,210,309,false,p);
                    path.moveTo(2.8f,3.8f); path.lineTo(2.8f,8.2f); path.lineTo(7.2f,8.2f);
                    path.moveTo(12,7); path.lineTo(12,12); path.lineTo(15.4f,14.1f);
                    break;
                case "arrow": case "down":
                    if ("down".equals(kind)) c.rotate(90,12,12);
                    c.drawLine(3,12,20,12,p);
                    path.moveTo(15,7); path.lineTo(20,12); path.lineTo(15,17);
                    break;
                case "mic":
                    c.drawRoundRect(8,2,16,15,4,4,p);
                    c.drawArc(4.5f,4,19.5f,18.5f,0,180,false,p);
                    c.drawLine(12,19,12,22,p);
                    break;
                case "stop":
                    p.setStyle(Paint.Style.FILL);
                    c.drawRoundRect(4,4,20,20,3,3,p);
                    break;
                case "shield":
                    path.moveTo(12,2); path.quadTo(16,4.6f,20,5); path.lineTo(20,11);
                    path.quadTo(20,18,12,22); path.quadTo(4,18,4,11);
                    path.lineTo(4,5); path.quadTo(8,4.6f,12,2); path.close();
                    path.moveTo(8.5f,11.6f); path.lineTo(11,14); path.lineTo(15.8f,9.2f);
                    break;
            }
            c.drawPath(path,p);
        }
        private void fillLogo(Canvas c) {
            p.setStyle(Paint.Style.FILL);
            p.setColor(0xff075842);
            c.drawRoundRect(0,0,24,24,7,7,p);
            p.setColor(0xffa4e89a);
            path.moveTo(11.7f,7.8f);
            path.quadTo(11.5f,3.1f,17.4f,4.2f);
            path.quadTo(16.9f,8,11.7f,7.8f);
            c.drawPath(path,p);
            path.rewind();
            p.setColor(PAPER);
            for (int i = 0; i < 5; i++) {
                float h = i == 2 ? 4.6f : i == 1 || i == 3 ? 4.1f : 2.2f;
                float x = 5.6f + 3.2f*i, y = i == 2 ? 14.2f : 12.9f;
                c.drawRoundRect(x-.85f,y-h,x+.85f,y+h,1,1,p);
            }
        }
    }

    /** Hand-drawn kiwi and native fern. All coordinates are in a 222 x 163 view box. */
    private final class Illustration extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        Illustration() {
            super(context);
            p.setStrokeJoin(Paint.Join.ROUND);
            p.setStrokeCap(Paint.Cap.ROUND);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }
        private void fill(int color) {
            p.setColor(color);
            p.setStyle(Paint.Style.FILL);
        }
        private void stroke(int color, float width) {
            p.setColor(color);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(width);
        }
        private void leaf(Canvas c, float x, float y, float degrees, int color) {
            c.save();
            c.rotate(degrees,x,y);
            fill(color);
            path.rewind();
            path.moveTo(x,y); path.quadTo(x-8,y-3,x-10,y-15);
            path.quadTo(x+1,y-10,x,y); path.close();
            c.drawPath(path,p);
            c.restore();
        }
        @Override protected void onDraw(Canvas c) {
            float scale = Math.min(getWidth()/222f, getHeight()/163f);
            c.translate((getWidth()-222*scale)/2, (getHeight()-163*scale)/2);
            c.scale(scale,scale);
            fill(0xffe5f2e8);
            c.drawCircle(110,83,74,p);
            fill(0xffd0e8da);
            c.drawOval(33,134,187,149,p);
            // Fern fronds, drawn behind the bird.
            stroke(0xff62a58a,2);
            path.rewind(); path.moveTo(59,139); path.quadTo(49,111,22,90);
            path.moveTo(48,139); path.quadTo(37,126,21,123);
            c.drawPath(path,p);
            leaf(c,30,96,-6,0xff64aa8a); leaf(c,37,104,28,0xff4f9579);
            leaf(c,41,108,-44,0xff6eae91); leaf(c,47,115,30,0xff69a58b);
            leaf(c,51,122,-43,0xff438e74); leaf(c,28,125,-35,0xff69a58b);
            leaf(c,39,131,-52,0xff438e74);
            stroke(0xff408c6e,2);
            path.rewind(); path.moveTo(168,138); path.quadTo(175,121,195,113);
            c.drawPath(path,p);
            leaf(c,178,126,44,0xff65a689); leaf(c,184,121,117,0xff418668);
            leaf(c,192,115,95,0xff65a689);
            // Feet and beak.
            stroke(0xffae6d31,4);
            path.rewind(); path.moveTo(85,119); path.lineTo(83,139); path.lineTo(93,139);
            path.moveTo(107,117); path.lineTo(110,139); path.lineTo(120,139);
            c.drawPath(path,p);
            fill(0xffd99a42);
            path.rewind(); path.moveTo(148,79); path.quadTo(168,83,184,106);
            path.quadTo(164,92,145,89); path.close();
            c.drawPath(path,p);
            // Round body, tiny flecks of plumage and a warm chest.
            fill(INK);
            path.rewind(); path.moveTo(55,100);
            path.cubicTo(55,76,73,60,99,60);
            path.cubicTo(112,60,117,52,132,52);
            path.cubicTo(148,52,158,64,155,80);
            path.cubicTo(153,89,143,92,139,100);
            path.cubicTo(133,117,120,130,94,130);
            path.cubicTo(72,130,55,119,55,100);
            path.close(); c.drawPath(path,p);
            fill(0xff286553);
            path.rewind(); path.moveTo(67,103); path.cubicTo(69,83,93,72,111,80);
            path.cubicTo(97,82,98,107,67,103); path.close(); c.drawPath(path,p);
            stroke(0xff86b7a2,2);
            c.drawLine(77,85,82,82,p); c.drawLine(83,93,89,89,p); c.drawLine(91,82,95,80,p);
            fill(0xfff5c56a); c.drawCircle(140,71,5.2f,p);
            fill(INK); c.drawCircle(140.6f,71,3.4f,p);
            fill(PAPER); c.drawCircle(141.8f,69.9f,1.1f,p);
            // Three sound waves, and a scatter of seeds.
            stroke(GREEN,3.1f);
            for (int i = 0; i < 3; i++) {
                float radius = 9 + i*7.5f;
                c.drawArc(151-radius,50-radius,151+radius,50+radius,-79,66,false,p);
            }
            fill(0xffe6ad50); c.drawCircle(54,48,3.2f,p); c.drawCircle(193,70,2.5f,p);
            fill(0xff78b199); c.drawCircle(40,61,2.4f,p); c.drawCircle(188,39,2,p);
        }
    }
}

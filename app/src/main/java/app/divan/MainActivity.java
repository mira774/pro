package app.divan;

import android.Manifest;
import android.app.Activity;
import android.content.*;
import android.content.pm.*;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.media.projection.*;
import android.os.*;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import java.util.*;
import org.webrtc.*;

public class MainActivity extends Activity {
    static final int ROOM = 0xFF173A3A, DEEP = 0xFF0F2A2B, SEAM = 0xFF2D5655, LAMP = 0xFFF4C95D, TEXT = 0xFFEAF1EA, DIM = 0xFFA9C2BB;
    private Watcher watcher; private SurfaceViewRenderer pic; private Button micBtn; private boolean micOn; private String typed = "";

    @Override protected void onCreate(Bundle b) { super.onCreate(b); ShareService.onChange = () -> runOnUiThread(() -> { if (watcher == null) home(); }); home(); }
    @Override protected void onDestroy() { ShareService.onChange = () -> { }; leave(); super.onDestroy(); }
    @Override public void onBackPressed() { if (watcher != null) { leave(); home(); } else super.onBackPressed(); }

    // ---------- вид ----------
    private int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }
    private TextView text(String s, float size, int color, boolean bold) { TextView t = new TextView(this); t.setText(s); t.setTextSize(size); t.setTextColor(color); if (bold) t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL)); return t; }
    private GradientDrawable box(int fill, int line) { GradientDrawable g = new GradientDrawable(); g.setColor(fill); g.setCornerRadius(dp(6)); g.setStroke(dp(1), line); return g; }
    private Button button(String s, boolean main, View.OnClickListener l) { Button b = new Button(this); b.setText(s); b.setAllCaps(false); b.setTextSize(17); b.setStateListAnimator(null); b.setTextColor(main ? 0xFF22250F : TEXT); b.setBackground(box(main ? LAMP : DEEP, main ? LAMP : SEAM)); b.setPadding(dp(14), 0, dp(14), 0); b.setOnClickListener(l); return b; }
    private void add(LinearLayout box, View v, int top) { LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, v instanceof TextView && !(v instanceof Button) && !(v instanceof EditText) ? -2 : dp(54)); p.topMargin = dp(top); box.addView(v, p); }

    private void home() {
        LinearLayout c = new LinearLayout(this); c.setOrientation(LinearLayout.VERTICAL); c.setPadding(dp(26), dp(40), dp(26), dp(30)); c.setGravity(Gravity.CENTER_VERTICAL);
        ShareService s = ShareService.now;
        if (s != null) {
            add(c, text("Экран показывается", 28, TEXT, true), 0);
            add(c, text(s.online ? (s.people().isEmpty() ? "Отправь другу код. Потом открывай игру, это окно можно свернуть." : "Смотрят: " + s.people()) : "Выхожу в сеть…", 16, DIM, false), 8);
            TextView k = text(s.code.substring(0, 5) + " " + s.code.substring(5), 34, LAMP, true); k.setTextIsSelectable(true); add(c, k, 24);
            add(c, button("Отправить код другу", true, v -> startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "Смотри мой экран. Приложение «Диван», код: " + s.code), "Отправить код"))), 18);
            if (s.micAllowed) add(c, button(s.sound.micOn ? "Выключить микрофон" : "Включить микрофон", false, v -> { s.sound.micOn = !s.sound.micOn; home(); }), 10);
            else add(c, text("Без разрешения на запись звука друг видит только картинку. Останови показ и начни снова, чтобы его дать.", 15, LAMP, false), 12);
            for (ShareService.Peer p : s.watching()) {
                boolean on = p.id.equals(s.driver);
                add(c, button((on ? "Забрать управление: " : "Дать управление: ") + p.name, on, v -> { if (on) s.give(null); else askControl(s, p); }), 10);
            }
            add(c, button("Остановить показ", false, v -> stopService(new Intent(this, ShareService.class))), 10);
            add(c, text("Друг видит всё на экране, включая уведомления и переписку. Включи «Не беспокоить».", 15, DIM, false), 22);
        } else {
            add(c, text("Диван", 38, TEXT, true), 0);
            add(c, text("Показывай другу игры и всё, что на экране.", 16, DIM, false), 4);
            add(c, button("Показывать мой экран", true, v -> askShare()), 28);
            add(c, text("Или посмотри экран друга", 19, TEXT, true), 40);
            EditText n = new EditText(this), e = new EditText(this); SharedPreferences sp = getPreferences(MODE_PRIVATE);
            for (EditText x : new EditText[]{n, e}) { x.setSingleLine(); x.setTextColor(TEXT); x.setHintTextColor(DIM); x.setTextSize(17); x.setBackground(box(DEEP, SEAM)); x.setPadding(dp(14), 0, dp(14), 0); }
            n.setHint("Как тебя зовут"); n.setText(sp.getString("name", "")); e.setHint("Код от друга"); e.setText(typed); e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
            add(c, n, 12); add(c, e, 10);
            add(c, button("Смотреть", false, v -> { String full = e.getText().toString(); typed = Signal.clean(full.substring(full.lastIndexOf(':') + 1));
                if (typed.length() != 10) { e.setError("В коде 10 букв и цифр"); return; }
                String name = n.getText().toString().trim(); sp.edit().putString("name", name).apply(); watch(typed, name.isEmpty() ? "Друг" : name); }), 10);
        }
        ScrollView sv = new ScrollView(this); sv.setFillViewport(true); sv.setBackgroundColor(ROOM); sv.addView(c); setContentView(sv);
    }

    // ---------- управление ----------
    private void askControl(ShareService s, ShareService.Peer p) {
        if (ControlService.now == null) {
            new android.app.AlertDialog.Builder(this).setTitle("Нужно разрешение").setMessage("Найди в списке «Диван: управление другом» и включи.\n\nЕсли Android пишет, что настройка ограничена: Настройки → Приложения → Диван → три точки → «Разрешить ограниченные настройки», потом попробуй снова.")
                .setPositiveButton("Открыть настройки", (d, w) -> startActivity(new Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS))).setNegativeButton("Не сейчас", null).show(); return;
        }
        new android.app.AlertDialog.Builder(this).setTitle(p.name + " сможет управлять телефоном").setMessage("Он сможет открывать приложения и нажимать всё, что можешь нажать ты: сообщения, покупки, настройки. Давай управление только тому, кого знаешь. Забрать его можно здесь или в уведомлении.")
            .setPositiveButton("Дать управление", (d, w) -> { if (ShareService.now == s && s.watching().contains(p)) s.give(p.id); }).setNegativeButton("Отмена", null).show();
    }
    private int fw, fh; private final List<Float> path = new ArrayList<>(); private long down;
    /** Палец на картинке превращается в касание на телефоне друга. Отправляется, когда палец отпущен. */
    private boolean finger(View v, MotionEvent e) {
        if (watcher == null || fw == 0) return true;
        float k = Math.min((float) v.getWidth() / fw, (float) v.getHeight() / fh), ox = (v.getWidth() - fw * k) / 2, oy = (v.getHeight() - fh * k) / 2;
        float x = (e.getX() - ox) / (fw * k), y = (e.getY() - oy) / (fh * k); int a = e.getActionMasked();
        if (a == MotionEvent.ACTION_DOWN) { path.clear(); down = e.getEventTime(); if (x < 0 || y < 0 || x > 1 || y > 1) return true; path.add(x); path.add(y); }
        else if (a == MotionEvent.ACTION_CANCEL) path.clear();
        else if (!path.isEmpty() && path.size() < 780 && (a == MotionEvent.ACTION_MOVE || a == MotionEvent.ACTION_UP)) {
            int n = path.size(); if (Math.hypot(x - path.get(n - 2), y - path.get(n - 1)) > .006) { path.add(x); path.add(y); } }
        if (a == MotionEvent.ACTION_UP && !path.isEmpty()) {
            StringBuilder b = new StringBuilder("{\"g\":["); for (int i = 0; i < path.size(); i++) b.append(i > 0 ? "," : "").append(String.format(Locale.US, "%.4f", path.get(i)));
            watcher.drive(b.append("],\"ms\":").append(e.getEventTime() - down).append("}").toString()); path.clear();
        }
        return true;
    }

    // ---------- показ ----------
    private void askShare() {
        List<String> need = new ArrayList<>(); if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) need.add(Manifest.permission.RECORD_AUDIO);
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) need.add(Manifest.permission.POST_NOTIFICATIONS);
        if (need.isEmpty()) askScreen(); else requestPermissions(need.toArray(new String[0]), 1);
    }
    private void askScreen() {
        MediaProjectionManager m = getSystemService(MediaProjectionManager.class);
        startActivityForResult(Build.VERSION.SDK_INT >= 34 ? m.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay()) : m.createScreenCaptureIntent(), 5);
    }
    @Override public void onRequestPermissionsResult(int code, String[] p, int[] r) { super.onRequestPermissionsResult(code, p, r); if (code == 1) askScreen(); if (code == 2 && r.length > 0 && r[0] == PackageManager.PERMISSION_GRANTED) toggleMic(); }
    @Override protected void onActivityResult(int q, int res, Intent d) {
        super.onActivityResult(q, res, d); if (q != 5 || res != RESULT_OK || d == null) return;
        Intent i = new Intent(this, ShareService.class).putExtra("code", Signal.newCode()).putExtra("data", d);
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i); else startService(i);
    }

    // ---------- просмотр ----------
    private void watch(String code, String name) {
        FrameLayout f = new FrameLayout(this); f.setBackgroundColor(Color.BLACK); pic = new SurfaceViewRenderer(this); f.addView(pic, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        TextView st = text("", 19, TEXT, false); st.setGravity(Gravity.CENTER); st.setBackgroundColor(ROOM); st.setPadding(dp(30), 0, dp(30), 0); f.addView(st, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout bar = new LinearLayout(this); micOn = false; small = false; micBtn = button("Включить микрофон", false, v -> toggleMic()); bar.addView(micBtn, new LinearLayout.LayoutParams(-2, dp(48)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, dp(48)); lp.leftMargin = dp(8); bar.addView(button("Выйти", false, v -> { leave(); home(); }), lp);
        FrameLayout.LayoutParams bp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL); bp.bottomMargin = dp(20); f.addView(bar, bp);
        LinearLayout keys = new LinearLayout(this); keys.setVisibility(View.GONE); String[][] ks = {{"Назад", "back"}, {"Домой", "home"}, {"Окна", "apps"}};
        for (String[] x : ks) { LinearLayout.LayoutParams q = new LinearLayout.LayoutParams(-2, dp(48)); q.rightMargin = dp(6); Button kb = button(x[0], true, v -> { if (watcher != null) watcher.drive("{\"k\":\"" + x[1] + "\"}"); }); kb.setTextSize(14); kb.setMinWidth(0); kb.setMinimumWidth(0); keys.addView(kb, q); }
        bar.addView(keys, 0); boolean[] drive = {false};
        Runnable hide = () -> { if (!drive[0] && st.getVisibility() == View.GONE) bar.setVisibility(View.GONE); };
        f.setOnClickListener(v -> { bar.setVisibility(bar.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE); f.removeCallbacks(hide); f.postDelayed(hide, 4000); });
        setContentView(f); getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); setVolumeControlStream(android.media.AudioManager.STREAM_MUSIC);
        f.setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        SurfaceViewRenderer mine = pic;
        fw = fh = 0;
        watcher = new Watcher(this, code, name, mine, new Watcher.View() {
            @Override public void state(String s) { st.setText(s == null ? "" : s); st.setVisibility(s == null ? View.GONE : View.VISIBLE); bar.setVisibility(View.VISIBLE); if (s == null) f.postDelayed(hide, 4000); }
            @Override public void control(boolean on) {
                if (drive[0] == on) return; drive[0] = on; keys.setVisibility(on ? View.VISIBLE : View.GONE); bar.setVisibility(View.VISIBLE); shortBar(on);
                FrameLayout.LayoutParams q = (FrameLayout.LayoutParams) mine.getLayoutParams(); q.bottomMargin = on ? dp(76) : 0; mine.setLayoutParams(q);
                mine.setOnTouchListener(on ? (v, e) -> finger(v, e) : null); if (!on) f.postDelayed(hide, 4000);
                Toast.makeText(MainActivity.this, on ? "Друг дал тебе управление" : "Управление закончилось", Toast.LENGTH_SHORT).show();
            }
        });
        mine.init(watcher.egl.getEglBaseContext(), new RendererCommon.RendererEvents() {
            @Override public void onFirstFrameRendered() { }
            // экран поворачивается вслед за игрой друга
            @Override public void onFrameResolutionChanged(int w, int h, int rot) { runOnUiThread(() -> { if (watcher == null) return; fw = rot % 180 == 0 ? w : h; fh = rot % 180 == 0 ? h : w; setRequestedOrientation((rot % 180 == 0 ? w > h : h > w) ? ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE : ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT); }); }
        });
        mine.setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FIT); mine.setEnableHardwareScaler(true);
    }
    private boolean small;
    private void shortBar(boolean s) { small = s; micBtn.setTextSize(s ? 14 : 17); micBtn.setText(s ? (micOn ? "Мик. вкл" : "Мик. выкл") : (micOn ? "Выключить микрофон" : "Включить микрофон")); }
    private void toggleMic() {
        if (watcher == null) return;
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) { requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 2); return; }
        micOn = !micOn; watcher.mic(micOn); shortBar(small);
    }
    private void leave() {
        if (watcher == null) return; Watcher w = watcher; watcher = null; w.close(); if (pic != null) pic.release(); pic = null; w.egl.release();
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
    }
}

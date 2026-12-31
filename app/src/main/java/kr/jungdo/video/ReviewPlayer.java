package kr.jungdo.video;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.SoundEffectConstants;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.VideoView;

import org.json.JSONArray;
import org.json.JSONObject;

/** 12/31 쇼츠 이어서 검수하기: 한 편씩 저절로 나오고, 아래 단추를 누르면 바로 다음 편으로. 올리는 일은 화면(JS)이 맡아요 */
final class ReviewPlayer {
    interface Out { void act(String id, String what); void end(); }

    private final Activity a; private final JSONArray list; private final Out out;
    private final Dialog dlg; private final VideoView vv; private final TextView name, sub, speed, prev; private final SeekBar bar;
    private final Handler h = new Handler(Looper.getMainLooper());
    private int i; private long at; private boolean fast, drag, dead; private android.media.MediaPlayer mp;

    ReviewPlayer(Activity a, JSONArray list, Out out) {
        this.a = a; this.list = list; this.out = out;
        dlg = new Dialog(a, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        if (dlg.getWindow() != null) dlg.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        LinearLayout root = new LinearLayout(a); root.setOrientation(LinearLayout.VERTICAL); root.setBackgroundColor(Color.BLACK);

        LinearLayout top = row(); top.setPadding(dp(12), dp(14), dp(12), dp(10));
        top.addView(btn("닫기", 0xFF2A2F3A, Color.WHITE, 15, v -> dlg.dismiss()), new LinearLayout.LayoutParams(dp(72), dp(48)));
        LinearLayout mid = new LinearLayout(a); mid.setOrientation(LinearLayout.VERTICAL); mid.setGravity(Gravity.CENTER);
        name = text(21, true); sub = text(14, false); sub.setTextColor(0xFFB5BCC9); mid.addView(name); mid.addView(sub);
        top.addView(mid, new LinearLayout.LayoutParams(0, -2, 1));
        speed = btn("2배속", 0xFF2A2F3A, Color.WHITE, 15, v -> { fast = !fast; paintSpeed(); applySpeed(); });
        top.addView(speed, new LinearLayout.LayoutParams(dp(72), dp(48)));
        root.addView(top, new LinearLayout.LayoutParams(-1, -2));

        FrameLayout box = new FrameLayout(a); vv = new VideoView(a);
        box.addView(vv, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER)); root.addView(box, new LinearLayout.LayoutParams(-1, 0, 1));
        box.setOnClickListener(v -> { if (vv.isPlaying()) vv.pause(); else vv.start(); });
        box.setContentDescription("멈추기, 이어 보기");

        bar = new SeekBar(a); bar.setPadding(dp(18), dp(10), dp(18), dp(10)); root.addView(bar, new LinearLayout.LayoutParams(-1, dp(38)));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean user) { if (user && vv.getDuration() > 0) vv.seekTo((int) (vv.getDuration() * (long) p / 1000)); }
            @Override public void onStartTrackingTouch(SeekBar s) { drag = true; }
            @Override public void onStopTrackingTouch(SeekBar s) { drag = false; }
        });
        bar.setMax(1000);

        LinearLayout r1 = row(); r1.setPadding(dp(12), dp(4), dp(12), 0);
        prev = btn("이전", 0xFF2A2F3A, Color.WHITE, 16, v -> { if (i > 0) { i--; show(); } });
        r1.addView(prev, cell(1)); r1.addView(btn("편집하기", 0xFF2A2F3A, Color.WHITE, 16, v -> { String id = cur().optString("id"); dlg.dismiss(); out.act(id, "edit"); }), cell(1));
        root.addView(r1, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout r2 = row(); r2.setPadding(dp(12), dp(8), dp(12), dp(26));
        r2.addView(btn("안 올리기", 0xFF4A505E, Color.WHITE, 18, v -> pick("no")), cell(1));
        r2.addView(btn("올리기", 0xFFFFCF3F, 0xFF17191F, 18, v -> pick("up")), cell(1.5f));
        root.addView(r2, new LinearLayout.LayoutParams(-1, -2));

        vv.setOnPreparedListener(m -> { mp = m; m.setLooping(true); applySpeed(); vv.start(); });
        vv.setOnErrorListener((m, x, y) -> { sub.setText("이 영상은 열 수 없어요. 안 올리기를 눌러 주세요"); return true; });
        dlg.setContentView(root);
        dlg.setOnDismissListener(d -> { dead = true; h.removeCallbacksAndMessages(null); vv.stopPlayback(); out.end(); });
    }

    void open() { dlg.show(); show(); tick(); }
    private JSONObject cur() { JSONObject o = list.optJSONObject(i); return o == null ? new JSONObject() : o; }
    private void show() {
        JSONObject o = cur(); mp = null; at = android.os.SystemClock.uptimeMillis(); name.setText(o.optString("who")); sub.setText(o.optString("kind") + " · " + (i + 1) + " / " + list.length());
        prev.setAlpha(i > 0 ? 1f : .35f); bar.setProgress(0); paintSpeed(); vv.setVideoURI(Uri.parse(o.optString("uri")));
    }
    private void pick(String w) { if (dead || android.os.SystemClock.uptimeMillis() - at < 700) return;   /* 두 번 눌려서 다음 아이 것까지 넘어가지 않게 */ out.act(cur().optString("id"), w); if (i + 1 < list.length()) { i++; show(); } else dlg.dismiss(); }
    private void tick() { if (dead) return; try { int d = vv.getDuration(); if (!drag && d > 0) bar.setProgress((int) (vv.getCurrentPosition() * 1000L / d)); } catch (Exception ignored) {} h.postDelayed(this::tick, 200); }
    private void applySpeed() { try { if (mp != null) { boolean was = vv.isPlaying(); mp.setPlaybackParams(mp.getPlaybackParams().setSpeed(fast ? 2f : 1f)); if (!was) vv.pause(); } } catch (Exception ignored) {} }
    private void paintSpeed() { ((GradientDrawable) speed.getBackground()).setColor(fast ? 0xFFFFCF3F : 0xFF2A2F3A); speed.setTextColor(fast ? 0xFF17191F : Color.WHITE); }

    private int dp(float v) { return Math.round(v * a.getResources().getDisplayMetrics().density); }
    private LinearLayout row() { LinearLayout l = new LinearLayout(a); l.setGravity(Gravity.CENTER_VERTICAL); return l; }
    private LinearLayout.LayoutParams cell(float w) { LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(58), w); p.setMargins(dp(4), 0, dp(4), 0); return p; }
    private TextView text(float s, boolean b) { TextView t = new TextView(a); t.setTextColor(Color.WHITE); t.setTextSize(s); t.setGravity(Gravity.CENTER); t.setSingleLine(true); if (b) t.setTypeface(Typeface.DEFAULT_BOLD); return t; }
    @SuppressWarnings("ClickableViewAccessibility")
    private TextView btn(String s, int bg, int fg, float size, View.OnClickListener c) {
        TextView t = text(size, true); t.setText(s); t.setTextColor(fg); GradientDrawable g = new GradientDrawable(); g.setColor(bg); g.setCornerRadius(dp(18)); t.setBackground(g);
        t.setOnClickListener(v -> { v.playSoundEffect(SoundEffectConstants.CLICK); v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY); c.onClick(v); });
        t.setOnTouchListener((v, e) -> { int k = e.getActionMasked(); if (k == MotionEvent.ACTION_DOWN) v.animate().scaleX(.94f).scaleY(.94f).setDuration(70); else if (k == MotionEvent.ACTION_UP || k == MotionEvent.ACTION_CANCEL) v.animate().scaleX(1f).scaleY(1f).setDuration(130); return false; });
        return t;
    }
}

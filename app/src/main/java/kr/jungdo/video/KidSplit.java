package kr.jungdo.video;

import android.content.ContentUris;
import android.content.Context;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.util.Base64;

import androidx.media3.common.Effect;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.transformer.Composition;
import androidx.media3.transformer.DefaultEncoderFactory;
import androidx.media3.transformer.EditedMediaItem;
import androidx.media3.transformer.EditedMediaItemSequence;
import androidx.media3.transformer.Effects;
import androidx.media3.transformer.ExportException;
import androidx.media3.transformer.ExportResult;
import androidx.media3.transformer.Transformer;
import androidx.media3.transformer.VideoEncoderSettings;

import com.google.common.collect.ImmutableList;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;

/**
 * 1/1 여러 명 찍은 영상 나누기: 어디까지 나눴는지 기억하기 + 아이별 영상 저장하기.
 * 원본 영상은 절대 고치거나 지우지 않아요. 모든 값은 메인 스레드에서만 바꿔요.
 */
final class KidSplit {

    static final class Kid {
        String name = "";                             // "" = 아무도 없는 장면이라 버린 것
        List<long[]> pieces = new ArrayList<>();      // 이 아이 몫으로 떼어 낸 곳 (남은 영상에서 빠짐)
        List<long[]> segs = new ArrayList<>();        // 그중 실제로 저장할 곳 (편집 뒤)
        String crop = "", uri = "", st = "wait", err = "";   // st: wait 저장 기다림 · ok 저장됨 · err 실패 · drop 버림
        int no = 0, rev = 0;                          // no: 몇 번째 아이(저장 시각을 1초씩 달리해서 안 겹치게)
    }

    static final class Project {
        String id = "", uri = "", file = "", kind = "태권도", th = "";
        long dur = 0, date = 0, at = 0; int seq = 0;
        List<long[]> remain = new ArrayList<>();
        final List<Kid> kids = new ArrayList<>();
        /** 이름은 정했지만 아직 완료를 안 누른 아이 */
        Kid draft; int draftOld = -1;
        boolean finished() { return draft == null && remain.isEmpty(); }
        Kid find(String name) { for (Kid k : kids) if (k.name.equals(name) && !k.name.isEmpty()) return k; return null; }
    }

    private static final Handler main = new Handler(Looper.getMainLooper());
    private static final TreeMap<String, Project> all = new TreeMap<>();
    private static boolean loaded = false, busy = false;
    /** 바뀌었을 때 알려 줄 곳: 나누기 화면, 앱 첫 화면 */
    static Runnable onEdit, onWeb;

    private KidSplit() {}

    // ------------------------------------------------ 기억하기
    private static File dir(Context c) { File d = new File(c.getFilesDir(), "kidsplit"); d.mkdirs(); return d; }

    private static JSONArray segsOut(List<long[]> a) throws Exception { JSONArray o = new JSONArray(); for (long[] g : a) { JSONArray x = new JSONArray(); x.put(g[0]); x.put(g[1]); o.put(x); } return o; }
    private static List<long[]> segsIn(JSONArray a) throws Exception { List<long[]> o = new ArrayList<>(); if (a != null) for (int i = 0; i < a.length(); i++) o.add(new long[]{a.getJSONArray(i).getLong(0), a.getJSONArray(i).getLong(1)}); return o; }

    private static JSONObject kidOut(Kid k) throws Exception {
        JSONObject o = new JSONObject();
        o.put("name", k.name); o.put("pieces", segsOut(k.pieces)); o.put("segs", segsOut(k.segs)); o.put("crop", k.crop);
        o.put("uri", k.uri); o.put("st", k.st); o.put("err", k.err); o.put("no", k.no); o.put("rev", k.rev);
        return o;
    }
    private static Kid kidIn(JSONObject o) throws Exception {
        Kid k = new Kid();
        k.name = o.optString("name"); k.pieces = segsIn(o.optJSONArray("pieces")); k.segs = segsIn(o.optJSONArray("segs")); k.crop = o.optString("crop");
        k.uri = o.optString("uri"); k.st = o.optString("st", "wait"); k.err = o.optString("err"); k.no = o.optInt("no"); k.rev = o.optInt("rev");
        return k;
    }

    static void save(Context c, Project p) {
        try {
            JSONObject o = new JSONObject();
            o.put("id", p.id); o.put("uri", p.uri); o.put("file", p.file); o.put("kind", p.kind); o.put("th", p.th);
            o.put("dur", p.dur); o.put("date", p.date); o.put("at", p.at); o.put("seq", p.seq); o.put("remain", segsOut(p.remain));
            JSONArray ks = new JSONArray(); for (Kid k : p.kids) ks.put(kidOut(k)); o.put("kids", ks);
            if (p.draft != null) { o.put("draft", kidOut(p.draft)); o.put("draftOld", p.draftOld); }
            // 쓰다가 꺼져도 앞의 기록이 안 깨지게: 옆에 다 쓴 다음 바꿔치기
            File f = new File(dir(c), p.id + ".json"), t = new File(dir(c), p.id + ".tmp");
            try (FileOutputStream os = new FileOutputStream(t)) { os.write(o.toString().getBytes(StandardCharsets.UTF_8)); os.getFD().sync(); }
            if (!t.renameTo(f)) throw new Exception("rename");
        } catch (Exception e) { android.util.Log.e("KidSplit", "save", e); }
    }

    static void load(Context c) {
        if (loaded) return;
        loaded = true;
        File[] fs = dir(c).listFiles();
        if (fs != null) for (File f : fs) if (f.getName().endsWith(".json")) try (InputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream b = new ByteArrayOutputStream(); byte[] buf = new byte[8192]; int n; while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
            JSONObject o = new JSONObject(b.toString("UTF-8")); Project p = new Project();
            p.id = o.getString("id"); p.uri = o.getString("uri"); p.file = o.optString("file"); p.kind = o.optString("kind"); p.th = o.optString("th");
            p.dur = o.getLong("dur"); p.date = o.getLong("date"); p.at = o.optLong("at"); p.seq = o.optInt("seq"); p.remain = segsIn(o.getJSONArray("remain"));
            JSONArray ks = o.getJSONArray("kids"); for (int i = 0; i < ks.length(); i++) p.kids.add(kidIn(ks.getJSONObject(i)));
            if (o.has("draft")) { p.draft = kidIn(o.getJSONObject("draft")); p.draftOld = o.optInt("draftOld", -1); }
            all.put(p.id, p);
        } catch (Exception e) { android.util.Log.e("KidSplit", "load " + f.getName(), e); }
    }

    static Project get(Context c, String id) { load(c); return id == null ? null : all.get(id); }

    /** 새로 시작. 같은 영상을 하다 만 것이 있으면 그것을 이어서 */
    static Project open(Context c, Uri u, String kind) throws Exception {
        load(c);
        for (Project q : all.values()) if (q.uri.equals(u.toString()) && !q.finished()) return q;
        Project p = new Project();
        p.at = System.currentTimeMillis(); p.id = "s" + p.at; p.uri = u.toString(); p.kind = kind;
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try {
            r.setDataSource(c, u);
            p.dur = Long.parseLong(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION));
            try {
                Bitmap b = r.getFrameAtTime(Math.min(1500000L, p.dur * 500L), MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
                if (b != null) {
                    float k = 240f / Math.max(b.getWidth(), b.getHeight()); ByteArrayOutputStream bo = new ByteArrayOutputStream();
                    Bitmap.createScaledBitmap(b, Math.max(1, Math.round(b.getWidth() * k)), Math.max(1, Math.round(b.getHeight() * k)), true).compress(Bitmap.CompressFormat.JPEG, 72, bo);
                    p.th = "data:image/jpeg;base64," + Base64.encodeToString(bo.toByteArray(), Base64.NO_WRAP);
                }
            } catch (Exception ignored) {}
        } finally { try { r.release(); } catch (Exception ignored) {} }
        if (p.dur < 600) throw new Exception("영상이 너무 짧아요");
        // 찍은 날짜: 저장 폴더의 달이 찍은 달과 맞게
        try (Cursor q = c.getContentResolver().query(u, null, null, null, null)) {
            if (q != null && q.moveToFirst()) {
                int i = q.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME); if (i >= 0 && !q.isNull(i)) p.file = q.getString(i);
                i = q.getColumnIndex(MediaStore.MediaColumns.DATE_TAKEN); if (i >= 0 && !q.isNull(i)) p.date = q.getLong(i);
                if (p.date <= 0) { i = q.getColumnIndex(MediaStore.MediaColumns.DATE_ADDED); if (i >= 0 && !q.isNull(i)) p.date = q.getLong(i) * 1000L; }
            }
        } catch (Exception ignored) {}
        if (p.date <= 0) p.date = p.at;
        p.remain.add(new long[]{0, p.dur});
        all.put(p.id, p); save(c, p);
        return p;
    }

    /** 목록에서만 빼요. 저장한 아이 영상과 원본은 그대로 */
    static void forget(Context c, String id) { load(c); all.remove(id); new File(dir(c), id + ".json").delete(); changed(); }

    static String list(Context c) {
        load(c);
        JSONArray a = new JSONArray();
        try {
            for (Project p : all.descendingMap().values()) {
                JSONObject o = new JSONObject();
                o.put("id", p.id); o.put("file", p.file); o.put("kind", p.kind); o.put("dur", p.dur); o.put("date", p.date); o.put("th", p.th);
                List<long[]> left = p.draft == null ? p.remain : KidCut.join(p.remain, p.draft.pieces);
                o.put("left", KidCut.total(left)); o.put("done", p.finished()); o.put("draft", p.draft == null ? "" : p.draft.name);
                JSONArray ks = new JSONArray();
                for (Kid k : p.kids) if (!k.name.isEmpty()) { JSONObject x = new JSONObject(); x.put("name", k.name); x.put("ms", KidCut.total(k.segs)); x.put("st", k.st); x.put("err", k.err); ks.put(x); }
                o.put("kids", ks); a.put(o);
            }
        } catch (Exception ignored) {}
        return a.toString();
    }

    static void changed() { if (onEdit != null) onEdit.run(); if (onWeb != null) onWeb.run(); }

    // ------------------------------------------------ 나누기
    /** 완료를 누른 아이: 남은 영상에서 빼고 저장 줄에 세워요 */
    static void commit(Context c, Project p, List<long[]> segs, String crop) {
        Kid d = p.draft; if (d == null) return;
        Kid k = p.draftOld >= 0 && p.draftOld < p.kids.size() ? p.kids.get(p.draftOld) : null;
        if (k == null) { k = new Kid(); k.no = p.seq++; k.name = d.name; p.kids.add(k); }
        k.pieces = KidCut.copy(d.pieces); k.segs = KidCut.copy(segs); k.crop = crop == null ? "" : crop; k.st = "wait"; k.err = ""; k.rev++;
        p.remain = KidCut.minus(p.remain, d.pieces);
        p.draft = null; p.draftOld = -1;
        save(c, p); changed(); next(c);
    }

    /** 아무도 안 나오는 장면 버리기 */
    static void drop(Context c, Project p, List<long[]> pieces) {
        Kid k = new Kid(); k.pieces = KidCut.copy(pieces); k.st = "drop"; p.kids.add(k);
        p.remain = KidCut.minus(p.remain, pieces);
        save(c, p); changed();
    }

    /** 이 아이만 되돌리기: 저장했던 영상을 지우고, 떼어 낸 곳을 남은 영상에 다시 붙여요 */
    static void undo(Context c, Project p, Kid k) {
        if (!p.kids.remove(k)) return;
        k.rev++;
        erase(c, k.uri); k.uri = "";
        p.remain = KidCut.join(p.remain, k.pieces);
        save(c, p); changed();
    }

    static void retry(Context c, Project p, Kid k) { k.st = "wait"; k.err = ""; save(c, p); changed(); next(c); }

    private static void erase(Context c, String uri) { if (uri != null && !uri.isEmpty()) try { c.getContentResolver().delete(Uri.parse(uri), null, null); } catch (Exception e) { android.util.Log.w("KidSplit", "erase", e); } }

    // ------------------------------------------------ 저장 (한 번에 한 명씩, 뒤에서)
    static int waiting(Project p) { int n = 0; for (Kid k : p.kids) if ("wait".equals(k.st)) n++; return n; }

    /** 앱이 꺼져서 못 끝낸 저장도 다시 시작해요 */
    static void next(Context cx) {
        final Context c = cx.getApplicationContext();
        load(c);
        if (busy) return;
        for (Project p : all.values()) for (Kid k : p.kids) if ("wait".equals(k.st)) { busy = true; export(c, p, k, k.rev, 0); return; }
    }

    private static void end(Context c, Project p, Kid k, int rev, Uri out, String err) {
        busy = false;
        if (k.rev != rev || !p.kids.contains(k)) { if (out != null) erase(c, out.toString()); }   // 저장하는 사이에 되돌렸거나 이어 붙인 것
        else if (out != null) { String old = k.uri; k.uri = out.toString(); k.st = "ok"; k.err = ""; if (all.containsKey(p.id)) save(c, p); erase(c, old); }
        else { k.st = "err"; k.err = err; if (all.containsKey(p.id)) save(c, p); }
        changed(); next(c);
    }

    private static void export(final Context c, final Project p, final Kid k, final int rev, final int tries) {
        final Uri src = Uri.parse(p.uri);
        final List<long[]> segs = KidCut.copy(k.segs); final String crop = k.crop, name = k.name, kind = p.kind; final long date = p.date + k.no * 1000L + (k.rev - 1) * 60000L;   // 이어 붙여 다시 저장한 것도 이름이 안 겹치게
       
        File d = new File(c.getCacheDir(), "kidsplit"); d.mkdirs();
        if (tries == 0) { File[] old = d.listFiles(); if (old != null) for (File f : old) f.delete(); }
        final File out = new File(d, "k_" + System.nanoTime() + ".mp4");
        try {
            int br = 0, w = 0, h = 0; String mime = "";
            MediaMetadataRetriever r = new MediaMetadataRetriever();
            try {
                r.setDataSource(c, src);
                String s = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE); if (s != null) br = Integer.parseInt(s);
                s = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH); if (s != null) w = Integer.parseInt(s);
                s = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT); if (s != null) h = Integer.parseInt(s);
            } finally { try { r.release(); } catch (Exception ignored) {} }
            List<EditedMediaItem> items = new ArrayList<>();
            for (long[] g : segs) {
                MediaItem.ClippingConfiguration.Builder cb = new MediaItem.ClippingConfiguration.Builder().setStartPositionMs(g[0]);
                if (g[1] < p.dur) cb.setEndPositionMs(g[1]);
                EditedMediaItem.Builder eb = new EditedMediaItem.Builder(new MediaItem.Builder().setUri(src).setClippingConfiguration(cb.build()).build());
                if (!crop.isEmpty()) {
                    String[] q = crop.split(","); float x = Float.parseFloat(q[0]), y = Float.parseFloat(q[1]), cw = Float.parseFloat(q[2]), ch = Float.parseFloat(q[3]);
                    List<Effect> fx = new ArrayList<>(); fx.add(new androidx.media3.effect.Crop(-1 + 2 * x, -1 + 2 * (x + cw), 1 - 2 * (y + ch), 1 - 2 * y));
                    eb.setEffects(new Effects(new ArrayList<>(), fx));
                }
                items.add(eb.build());
            }
            float area = 1; if (!crop.isEmpty()) { String[] q = crop.split(","); area = Math.max(0.2f, Float.parseFloat(q[2]) * Float.parseFloat(q[3])); }
            if (br <= 0) br = (int) Math.min(20_000_000L, Math.max(6_000_000L, (long) w * h * 5));
            br = (int) Math.max(4_000_000, Math.min(24_000_000, br * 1.1f) * area);   // 화질은 원본만큼
            final boolean[] fin = {false};
            final Transformer t = new Transformer.Builder(c)
                    .setVideoMimeType(MimeTypes.VIDEO_H264)
                    .setEncoderFactory(new DefaultEncoderFactory.Builder(c).setRequestedVideoEncoderSettings(new VideoEncoderSettings.Builder().setBitrate(br).build()).build())
                    .addListener(new Transformer.Listener() {
                        @Override public void onCompleted(Composition x, ExportResult res) {
                            if (fin[0]) return; fin[0] = true;
                            new Thread(() -> {
                                Uri u = null; String err = "";
                                try (InputStream in = new FileInputStream(out)) { u = MainActivity.albumPut(c, in, name, kind, date); }
                                catch (Exception e) { err = "앨범에 못 넣었어요: " + e.getMessage(); }
                                out.delete();
                                final Uri fu = u; final String fe = err;
                                main.post(() -> end(c, p, k, rev, fu, fe));
                            }).start();
                        }
                        @Override public void onError(Composition x, ExportResult res, ExportException e) {
                            if (fin[0]) return; fin[0] = true;
                            android.util.Log.e("KidSplit", "export", e);
                            out.delete();
                            if (tries < 1 && k.rev == rev) main.postDelayed(() -> export(c, p, k, rev, tries + 1), 1500);
                            else end(c, p, k, rev, null, "영상을 만들지 못했어요 (" + e.getErrorCodeName() + ")");
                        }
                    }).build();
            t.start(new Composition.Builder(new EditedMediaItemSequence(ImmutableList.copyOf(items), false)).build(), out.getAbsolutePath());
        } catch (Exception e) { out.delete(); main.post(() -> end(c, p, k, rev, null, "원본 영상을 못 읽었어요: " + e.getMessage())); }
    }
}

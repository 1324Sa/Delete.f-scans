// Delete.f — native storage scanner
// Author: Saleh Khaled Saleh Alzhrani (github.com/1324Sa)
package com.saleh1324.deletef;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaMetadataRetriever;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.StatFs;
import android.provider.Settings;
import android.util.Base64;
import android.webkit.MimeTypeMap;

import androidx.activity.result.ActivityResult;
import androidx.core.content.FileProvider;

import com.getcapacitor.JSArray;
import com.getcapacitor.JSObject;
import com.getcapacitor.PermissionState;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.ActivityCallback;
import com.getcapacitor.annotation.CapacitorPlugin;
import com.getcapacitor.annotation.Permission;
import com.getcapacitor.annotation.PermissionCallback;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@CapacitorPlugin(
    name = "DeleteF",
    permissions = {
        @Permission(alias = "storage", strings = {
            Manifest.permission.READ_EXTERNAL_STORAGE,
            Manifest.permission.WRITE_EXTERNAL_STORAGE
        })
    }
)
public class StoragePlugin extends Plugin {

    // ---- file types --------------------------------------------------------
    static final String T_VIDEO = "video", T_IMAGE = "image", T_AUDIO = "audio",
        T_DOC = "document", T_APK = "apk", T_ARCHIVE = "archive", T_OTHER = "other";

    static final Map<String, String> EXT_TYPE = new HashMap<>();
    static void ext(String type, String... exts) { for (String e : exts) EXT_TYPE.put(e, type); }
    static {
        ext(T_VIDEO, "mp4", "mkv", "avi", "mov", "3gp", "3g2", "webm", "flv", "wmv", "m4v", "ts", "mts", "m2ts", "mpeg", "mpg", "vob", "ogv", "rmvb");
        ext(T_IMAGE, "jpg", "jpeg", "png", "gif", "webp", "heic", "heif", "bmp", "dng", "raw", "cr2", "nef", "arw", "svg", "tif", "tiff", "ico", "avif");
        ext(T_AUDIO, "mp3", "m4a", "aac", "wav", "ogg", "oga", "opus", "flac", "amr", "wma", "mid", "midi", "3ga", "aiff");
        ext(T_DOC, "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "rtf", "odt", "ods", "odp", "csv", "epub", "md", "json", "xml", "html", "htm", "pages", "key", "numbers");
        ext(T_APK, "apk", "xapk", "apks", "apkm", "obb");
        ext(T_ARCHIVE, "zip", "rar", "7z", "tar", "gz", "tgz", "bz2", "xz", "iso");
    }

    static final Set<String> TEMP_EXT = new HashSet<>(Arrays.asList(
        "tmp", "temp", "log", "bak", "old", "part", "partial", "crdownload", "download",
        "dmp", "chk", "swp", "~", "thumbdata", "thumbdata3", "thumbdata4", "thumbdata5", "lck", "pending"));

    static final Set<String> TEMP_DIRS = new HashSet<>(Arrays.asList(
        "cache", ".cache", "caches", "temp", ".temp", "tmp", ".tmp", ".thumbnails", "thumbnails",
        ".trash", ".trashed", "trash", "lost.dir", "log", "logs", ".log", ".logs", "code_cache"));

    // hidden reasons
    static final int H_NAME = 1, H_PARENT = 2, H_NOMEDIA = 3;
    // temp reasons
    static final int TR_EXT = 1, TR_DIR = 2, TR_EMPTY_FILE = 3, TR_EMPTY_DIR = 4;

    static final long LARGE = 100L * 1024 * 1024;

    static final class Entry {
        String path, name, parent, ext, type;
        long size, mod;
        int hidden, temp;
        boolean dir, trashed;
    }

    static final class Ctx {
        final File dir; final boolean hiddenUp, nomediaUp, tempUp; final String top;
        Ctx(File d, boolean h, boolean n, boolean t, String top) { dir = d; hiddenUp = h; nomediaUp = n; tempUp = t; this.top = top; }
    }

    private volatile List<Entry> entries = new ArrayList<>();
    private volatile boolean scanning = false;
    private JSObject lastSummary = null;
    private final ExecutorService thumbPool = Executors.newFixedThreadPool(3);

    // ---- permission ----------------------------------------------------------
    private boolean hasAccess() {
        if (Build.VERSION.SDK_INT >= 30) return Environment.isExternalStorageManager();
        return getPermissionState("storage") == PermissionState.GRANTED;
    }

    private JSObject accessObj() {
        JSObject o = new JSObject();
        o.put("granted", hasAccess());
        o.put("sdk", Build.VERSION.SDK_INT);
        return o;
    }

    @PluginMethod
    public void checkAccess(PluginCall call) { call.resolve(accessObj()); }

    @PluginMethod
    public void requestAccess(PluginCall call) {
        if (hasAccess()) { call.resolve(accessObj()); return; }
        if (Build.VERSION.SDK_INT >= 30) {
            Intent i;
            try {
                i = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
                i.setData(Uri.parse("package:" + getContext().getPackageName()));
                startActivityForResult(call, i, "accessResult");
            } catch (Exception e) {
                i = new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION);
                startActivityForResult(call, i, "accessResult");
            }
        } else {
            requestPermissionForAlias("storage", call, "permResult");
        }
    }

    @ActivityCallback
    private void accessResult(PluginCall call, ActivityResult result) {
        if (call != null) call.resolve(accessObj());
    }

    @PermissionCallback
    private void permResult(PluginCall call) { call.resolve(accessObj()); }

    // ---- scan ----------------------------------------------------------------
    private List<File> roots() {
        List<File> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        File primary = Environment.getExternalStorageDirectory();
        out.add(primary); seen.add(primary.getAbsolutePath());
        try {
            for (File f : getContext().getExternalFilesDirs(null)) {
                if (f == null) continue;
                String p = f.getAbsolutePath();
                int k = p.indexOf("/Android/data");
                if (k <= 0) continue;
                String r = p.substring(0, k);
                if (seen.add(r)) out.add(new File(r));
            }
        } catch (Exception ignored) {}
        return out;
    }

    private static boolean isLink(File f) {
        if (Build.VERSION.SDK_INT >= 26) {
            try { return java.nio.file.Files.isSymbolicLink(f.toPath()); } catch (Exception e) { return false; }
        }
        return false;
    }

    @PluginMethod
    public void scan(PluginCall call) {
        if (!hasAccess()) { call.reject("NO_ACCESS"); return; }
        if (scanning) { call.reject("ALREADY_SCANNING"); return; }
        scanning = true;
        new Thread(() -> {
            try {
                call.resolve(doScan());
            } catch (Throwable t) {
                call.reject("Scan failed: " + t.getMessage());
            } finally {
                scanning = false;
            }
        }, "deletef-scan").start();
    }

    private JSObject doScan() {
        long t0 = System.currentTimeMillis();
        List<Entry> list = new ArrayList<>(20000);
        Map<String, long[]> dirDirect = new HashMap<>();   // folder -> [count, size] of its own files
        Map<String, long[]> topLevel = new HashMap<>();    // top folder -> [count, size] including subfolders
        long files = 0, dirs = 0, blocked = 0, lastNotify = 0;
        List<File> roots = roots();

        for (File root : roots) {
            String rootPath = root.getAbsolutePath();
            ArrayDeque<Ctx> stack = new ArrayDeque<>();
            stack.push(new Ctx(root, false, false, false, null));
            while (!stack.isEmpty()) {
                Ctx c = stack.pop();
                File[] kids = c.dir.listFiles();
                if (kids == null) { blocked++; continue; }
                dirs++;
                boolean isRoot = c.dir.getAbsolutePath().equals(rootPath);
                if (kids.length == 0 && !isRoot) {
                    Entry e = new Entry();
                    e.dir = true; e.path = c.dir.getAbsolutePath(); e.name = c.dir.getName();
                    File p = c.dir.getParentFile(); e.parent = p == null ? "" : p.getAbsolutePath();
                    e.ext = ""; e.type = T_OTHER; e.mod = c.dir.lastModified();
                    e.temp = TR_EMPTY_DIR;
                    e.hidden = c.dir.getName().startsWith(".") ? H_NAME : (c.hiddenUp ? H_PARENT : 0);
                    list.add(e);
                    continue;
                }
                boolean nomedia = c.nomediaUp;
                if (!nomedia) for (File k : kids) if (".nomedia".equalsIgnoreCase(k.getName())) { nomedia = true; break; }
                String dirPath = c.dir.getAbsolutePath();

                for (File k : kids) {
                    String name = k.getName();
                    boolean dotName = name.startsWith(".");
                    if (k.isDirectory()) {
                        if (isLink(k)) continue;
                        String low = name.toLowerCase(Locale.ROOT);
                        boolean hiddenUp = c.hiddenUp || dotName;
                        boolean tempUp = c.tempUp || TEMP_DIRS.contains(low);
                        String top = c.top != null ? c.top : (isRoot ? k.getAbsolutePath() : null);
                        stack.push(new Ctx(k, hiddenUp, nomedia, tempUp, top));
                        continue;
                    }
                    files++;
                    Entry e = new Entry();
                    e.path = k.getAbsolutePath(); e.name = name; e.parent = dirPath;
                    e.size = k.length(); e.mod = k.lastModified();
                    int dot = name.lastIndexOf('.');
                    e.ext = (dot > 0 && dot < name.length() - 1) ? name.substring(dot + 1).toLowerCase(Locale.ROOT) : "";
                    String t = EXT_TYPE.get(e.ext);
                    e.type = t == null ? T_OTHER : t;
                    boolean media = T_VIDEO.equals(e.type) || T_IMAGE.equals(e.type) || T_AUDIO.equals(e.type);

                    if (dotName) e.hidden = H_NAME;
                    else if (c.hiddenUp) e.hidden = H_PARENT;
                    else if (nomedia && media) e.hidden = H_NOMEDIA;

                    boolean isNomediaFile = ".nomedia".equalsIgnoreCase(name);
                    if (TEMP_EXT.contains(e.ext) || name.startsWith("~$") || name.endsWith("~")) e.temp = TR_EXT;
                    else if (c.tempUp) e.temp = TR_DIR;
                    else if (e.size == 0 && !isNomediaFile) e.temp = TR_EMPTY_FILE;

                    list.add(e);

                    long[] d = dirDirect.get(dirPath);
                    if (d == null) { d = new long[2]; dirDirect.put(dirPath, d); }
                    d[0]++; d[1] += e.size;
                    String top = isRoot ? null : c.top;
                    if (top != null) {
                        long[] tl = topLevel.get(top);
                        if (tl == null) { tl = new long[2]; topLevel.put(top, tl); }
                        tl[0]++; tl[1] += e.size;
                    }

                    if (files - lastNotify >= 400) {
                        lastNotify = files;
                        JSObject p = new JSObject();
                        p.put("files", files); p.put("dirs", dirs); p.put("path", dirPath);
                        notifyListeners("progress", p);
                    }
                }
            }
        }

        entries = list;

        JSObject s = new JSObject();
        s.put("files", files);
        s.put("dirs", dirs);
        s.put("blocked", blocked);
        s.put("durationMs", System.currentTimeMillis() - t0);
        s.put("scannedAt", System.currentTimeMillis());
        JSArray rootArr = new JSArray();
        for (File r : roots) rootArr.put(r.getAbsolutePath());
        s.put("roots", rootArr);
        s.put("sdk", Build.VERSION.SDK_INT);
        try {
            StatFs st = new StatFs(Environment.getExternalStorageDirectory().getAbsolutePath());
            JSObject so = new JSObject();
            so.put("total", st.getTotalBytes());
            so.put("free", st.getAvailableBytes());
            s.put("storage", so);
        } catch (Exception ignored) {}
        s.put("topFolders", topList(topLevel, 25));
        s.put("busyFolders", topList(dirDirect, 25));
        s.put("cats", catSummary(list));
        lastSummary = s;
        return s;
    }

    private static JSArray topList(Map<String, long[]> m, int n) {
        List<Map.Entry<String, long[]>> l = new ArrayList<>(m.entrySet());
        Collections.sort(l, (a, b) -> Long.compare(b.getValue()[1], a.getValue()[1]));
        JSArray out = new JSArray();
        for (int i = 0; i < l.size() && i < n; i++) {
            JSObject o = new JSObject();
            o.put("path", l.get(i).getKey());
            o.put("count", l.get(i).getValue()[0]);
            o.put("size", l.get(i).getValue()[1]);
            out.put(o);
        }
        return out;
    }

    private static void add(Map<String, long[]> m, String k, long size) {
        long[] v = m.get(k);
        if (v == null) { v = new long[2]; m.put(k, v); }
        v[0]++; v[1] += size;
    }

    private static JSObject catSummary(List<Entry> list) {
        Map<String, long[]> m = new HashMap<>();
        for (Entry e : list) {
            if (e.trashed) continue;
            if (!e.dir) { add(m, "all", e.size); add(m, "type:" + e.type, e.size); }
            if (e.hidden > 0) {
                add(m, "hidden", e.size);
                add(m, "hidden:" + e.hidden, e.size);
                if (!e.dir) add(m, "hiddenType:" + e.type, e.size);
            }
            if (e.temp > 0) { add(m, "temp", e.size); add(m, "temp:" + e.temp, e.size); }
            if (!e.dir && e.size >= LARGE) add(m, "large", e.size);
        }
        JSObject o = new JSObject();
        for (Map.Entry<String, long[]> x : m.entrySet()) {
            JSObject v = new JSObject();
            v.put("count", x.getValue()[0]);
            v.put("size", x.getValue()[1]);
            o.put(x.getKey(), v);
        }
        return o;
    }

    @PluginMethod
    public void summary(PluginCall call) {
        if (lastSummary == null) { call.resolve(new JSObject()); return; }
        lastSummary.put("cats", catSummary(entries));
        call.resolve(lastSummary);
    }

    // ---- query -----------------------------------------------------------------
    private boolean matches(Entry e, String cat, String type, int reason, String search, String folder) {
        if (e.trashed) return false;
        switch (cat) {
            case "hidden": if (e.hidden == 0 || (reason > 0 && e.hidden != reason)) return false; break;
            case "temp": if (e.temp == 0 || (reason > 0 && e.temp != reason)) return false; break;
            case "large": if (e.dir || e.size < LARGE) return false; break;
            default: if (e.dir) return false;
        }
        if (type != null && !type.isEmpty() && !"any".equals(type) && (e.dir || !type.equals(e.type))) return false;
        if (folder != null && !folder.isEmpty() && !(e.path.startsWith(folder + "/"))) return false;
        if (search != null && !search.isEmpty() && !e.path.toLowerCase(Locale.ROOT).contains(search)) return false;
        return true;
    }

    private JSObject toJson(Entry e) {
        JSObject o = new JSObject();
        o.put("path", e.path); o.put("name", e.name); o.put("parent", e.parent);
        o.put("size", e.size); o.put("mod", e.mod); o.put("ext", e.ext); o.put("type", e.type);
        o.put("hidden", e.hidden); o.put("temp", e.temp); o.put("dir", e.dir);
        return o;
    }

    @PluginMethod
    public void query(PluginCall call) {
        String cat = call.getString("cat", "all");
        String type = call.getString("type", "any");
        int reason = call.getInt("reason", 0);
        String sort = call.getString("sort", "size");
        boolean desc = call.getBoolean("desc", true);
        String search = call.getString("search", "");
        search = search == null ? "" : search.trim().toLowerCase(Locale.ROOT);
        String folder = call.getString("folder", "");
        int offset = call.getInt("offset", 0);
        int limit = call.getInt("limit", 60);
        boolean pathsOnly = call.getBoolean("pathsOnly", false);

        List<Entry> src = entries;
        List<Entry> hits = new ArrayList<>();
        long totalSize = 0;
        for (Entry e : src) if (matches(e, cat, type, reason, search, folder)) { hits.add(e); totalSize += e.size; }

        Comparator<Entry> cmp;
        if ("date".equals(sort)) cmp = (a, b) -> Long.compare(a.mod, b.mod);
        else if ("name".equals(sort)) cmp = (a, b) -> a.name.compareToIgnoreCase(b.name);
        else cmp = (a, b) -> Long.compare(a.size, b.size);
        if (desc) cmp = Collections.reverseOrder(cmp);
        Collections.sort(hits, cmp);

        JSObject r = new JSObject();
        r.put("total", hits.size());
        r.put("totalSize", totalSize);
        JSArray items = new JSArray();
        if (pathsOnly) {
            for (Entry e : hits) items.put(e.path);
        } else {
            for (int i = offset; i < hits.size() && i < offset + limit; i++) items.put(toJson(hits.get(i)));
        }
        r.put("items", items);
        call.resolve(r);
    }

    // ---- delete ------------------------------------------------------------------
    @PluginMethod
    public void delete(PluginCall call) {
        JSArray arr = call.getArray("paths");
        if (arr == null) { call.reject("No paths"); return; }
        List<String> paths = new ArrayList<>();
        for (int i = 0; i < arr.length(); i++) {
            String p = arr.optString(i, null);
            if (p != null && !p.isEmpty()) paths.add(p);
        }
        Set<String> done = new HashSet<>();
        JSArray failed = new JSArray();
        long freed = 0;
        for (String p : paths) {
            File f = new File(p);
            long len = f.isFile() ? f.length() : 0;
            boolean ok = !f.exists() || f.delete();   // folders: only removed when empty
            if (ok) { done.add(p); freed += len; } else failed.put(p);
        }
        for (Entry e : entries) if (done.contains(e.path)) e.trashed = true;
        // drop trashed entries
        List<Entry> keep = new ArrayList<>(entries.size());
        for (Iterator<Entry> it = entries.iterator(); it.hasNext(); ) { Entry e = it.next(); if (!e.trashed) keep.add(e); }
        entries = keep;
        try {
            if (!done.isEmpty())
                MediaScannerConnection.scanFile(getContext(), done.toArray(new String[0]), null, null);
        } catch (Exception ignored) {}
        JSObject r = new JSObject();
        r.put("deleted", done.size());
        r.put("freed", freed);
        r.put("failed", failed);
        call.resolve(r);
    }

    // ---- open / share --------------------------------------------------------------
    private Uri uriFor(File f) {
        Context ctx = getContext();
        return FileProvider.getUriForFile(ctx, ctx.getPackageName() + ".fileprovider", f);
    }

    private static String mimeOf(String path) {
        int dot = path.lastIndexOf('.');
        String ext = dot >= 0 ? path.substring(dot + 1).toLowerCase(Locale.ROOT) : "";
        String m = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
        if (m == null) {
            String t = EXT_TYPE.get(ext);
            if (T_VIDEO.equals(t)) m = "video/*";
            else if (T_IMAGE.equals(t)) m = "image/*";
            else if (T_AUDIO.equals(t)) m = "audio/*";
            else m = "*/*";
        }
        return m;
    }

    @PluginMethod
    public void open(PluginCall call) {
        String path = call.getString("path");
        if (path == null) { call.reject("No path"); return; }
        try {
            File f = new File(path);
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(uriFor(f), mimeOf(path));
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            Intent chooser = Intent.createChooser(i, f.getName());
            chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            getContext().startActivity(chooser);
            call.resolve();
        } catch (Exception e) {
            call.reject("CANNOT_OPEN");
        }
    }

    @PluginMethod
    public void share(PluginCall call) {
        String path = call.getString("path");
        if (path == null) { call.reject("No path"); return; }
        try {
            File f = new File(path);
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType(mimeOf(path));
            i.putExtra(Intent.EXTRA_STREAM, uriFor(f));
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            Intent chooser = Intent.createChooser(i, f.getName());
            chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            getContext().startActivity(chooser);
            call.resolve();
        } catch (Exception e) {
            call.reject("CANNOT_SHARE");
        }
    }

    // ---- thumbnails ------------------------------------------------------------------
    private static Bitmap scale(Bitmap b, int max) {
        if (b == null) return null;
        int w = b.getWidth(), h = b.getHeight();
        float r = Math.min(1f, (float) max / Math.max(w, h));
        if (r >= 1f) return b;
        return Bitmap.createScaledBitmap(b, Math.max(1, Math.round(w * r)), Math.max(1, Math.round(h * r)), true);
    }

    @PluginMethod
    public void thumb(PluginCall call) {
        final String path = call.getString("path");
        final String type = call.getString("type", T_IMAGE);
        if (path == null) { call.reject("No path"); return; }
        thumbPool.execute(() -> {
            JSObject r = new JSObject();
            Bitmap b = null;
            try {
                if (T_VIDEO.equals(type)) {
                    MediaMetadataRetriever mr = new MediaMetadataRetriever();
                    try {
                        mr.setDataSource(path);
                        String d = mr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
                        if (d != null) r.put("duration", Long.parseLong(d));
                        Bitmap frame = mr.getFrameAtTime(1_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
                        if (frame == null) frame = mr.getFrameAtTime();
                        b = scale(frame, 240);
                    } finally {
                        try { mr.release(); } catch (Exception ignored) {}
                    }
                } else {
                    BitmapFactory.Options o = new BitmapFactory.Options();
                    o.inJustDecodeBounds = true;
                    BitmapFactory.decodeFile(path, o);
                    int s = 1;
                    while (o.outWidth / (s * 2) >= 240 && o.outHeight / (s * 2) >= 240) s *= 2;
                    BitmapFactory.Options o2 = new BitmapFactory.Options();
                    o2.inSampleSize = s;
                    b = scale(BitmapFactory.decodeFile(path, o2), 240);
                }
                if (b != null) {
                    ByteArrayOutputStream bos = new ByteArrayOutputStream();
                    b.compress(Bitmap.CompressFormat.JPEG, 72, bos);
                    r.put("data", "data:image/jpeg;base64," + Base64.encodeToString(bos.toByteArray(), Base64.NO_WRAP));
                }
                call.resolve(r);
            } catch (Throwable t) {
                call.resolve(r); // no thumbnail — UI shows an icon instead
            }
        });
    }
}

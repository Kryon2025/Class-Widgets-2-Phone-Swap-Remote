package com.kryon.cw2phone;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;

/**
 * 应用内更新下载器：把 GitHub Release 的 APK 直链按「中国镜像 → GitHub 直连」的顺序下载到应用私有目录，
 * 下载完成后校验 APK（包名必须是本应用）再回调 UI 调起系统安装器。
 *
 * 镜像站前缀与电脑端插件（bridge/apk_download.py）保持一致：
 *   gh-proxy.com → ghproxy.net → GitHub 直连。
 * 每个源失败（HTTP 错误 / 超时 / 不完整 / 不是有效 APK）都会自动换下一个源。
 */
public final class UpdateDownloader {
    private static final String TAG = "CW2Update";
    /** 中国镜像站前缀（拼接完整 GitHub 地址，与插件端一致）。 */
    public static final String[] MIRROR_PREFIXES = {
            "https://gh-proxy.com/",
            "https://ghproxy.net/",
    };
    private static final int CONNECT_TIMEOUT_MS = 12000;
    private static final int READ_TIMEOUT_MS = 20000;
    private static final int BUFFER_SIZE = 64 * 1024;

    public interface Listener {
        /** 进度回调（主线程）。progress 为 -1 表示总大小未知。 */
        void onDownloadProgress(int progress, long received, long total, String sourceLabel);
        /** 结束回调（主线程）。ok=true 时 path 为校验通过的 APK 路径。 */
        void onDownloadFinished(boolean ok, String path, String version, String message);
    }

    private final Context context;
    private final Handler main = new Handler(Looper.getMainLooper());
    private Task current;

    public UpdateDownloader(Context context) {
        this.context = context.getApplicationContext();
    }

    /** 生成按优先级排列的下载地址：开启镜像时为 各镜像 + 直连，关闭时仅直连。 */
    public static String[] buildCandidates(String directUrl, boolean useMirror) {
        String direct = directUrl == null ? "" : directUrl.trim();
        if (direct.isEmpty()) return new String[0];
        if (!useMirror) return new String[]{direct};
        ArrayList<String> out = new ArrayList<>();
        for (String prefix : MIRROR_PREFIXES) out.add(prefix + direct);
        out.add(direct);
        return out.toArray(new String[0]);
    }

    /** 给下载地址起一个界面上显示的名字。 */
    public static String sourceLabel(String url) {
        if (url == null) return "GitHub 直连";
        if (url.startsWith("https://gh-proxy.com/")) return "中国镜像 gh-proxy.com";
        if (url.startsWith("https://ghproxy.net/")) return "中国镜像 ghproxy.net";
        return "GitHub 直连";
    }

    public void start(String directUrl, String version, boolean useMirror, Listener listener) {
        Task task = new Task(directUrl, version, useMirror, listener);
        Task old = current;
        current = task;
        if (old != null) old.cancel();
        task.start();
    }

    public void cancel() {
        Task old = current;
        current = null;
        if (old != null) old.cancel();
    }

    private String safeVersion(String version) {
        String v = version == null ? "" : version.trim();
        if (v.isEmpty()) v = "latest";
        return v.replaceAll("[^0-9A-Za-z._-]", "_");
    }

    private final class Task implements Runnable {
        private final String directUrl;
        private final String version;
        private final boolean useMirror;
        private final Listener listener;
        private volatile boolean cancelled;
        private volatile HttpURLConnection conn;
        private Thread thread;

        Task(String directUrl, String version, boolean useMirror, Listener listener) {
            this.directUrl = directUrl == null ? "" : directUrl.trim();
            this.version = version == null ? "" : version.trim();
            this.useMirror = useMirror;
            this.listener = listener;
        }

        void start() {
            thread = new Thread(this, "cw2-update-download");
            thread.start();
        }

        void cancel() {
            cancelled = true;
            HttpURLConnection c = conn;
            if (c != null) {
                try { c.disconnect(); } catch (Exception ignored) { }
            }
        }

        private boolean isActive() {
            return !cancelled && current == this;
        }

        private void progress(int percent, long received, long total, String label) {
            if (!isActive()) return;
            main.post(() -> {
                if (isActive() && listener != null) listener.onDownloadProgress(percent, received, total, label);
            });
        }

        private void finish(boolean ok, String path, String message) {
            if (!isActive()) return;
            main.post(() -> {
                if (isActive() && listener != null) listener.onDownloadFinished(ok, path, version, message);
            });
        }

        @Override
        public void run() {
            String[] candidates = buildCandidates(directUrl, useMirror);
            if (candidates.length == 0) {
                finish(false, "", "没有可用的下载地址");
                return;
            }
            File dir = new File(context.getFilesDir(), "updates");
            if (!dir.isDirectory() && !dir.mkdirs()) {
                finish(false, "", "无法创建更新下载目录");
                return;
            }
            String fileName = "CW2Phone-" + safeVersion(version) + ".apk";
            File part = new File(dir, fileName + ".part");
            File target = new File(dir, fileName);
            String lastError = "";
            for (String url : candidates) {
                if (!isActive()) return;
                String label = sourceLabel(url);
                boolean downloaded = false;
                try {
                    if (part.exists()) part.delete();
                    HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                    conn = c;
                    c.setConnectTimeout(CONNECT_TIMEOUT_MS);
                    c.setReadTimeout(READ_TIMEOUT_MS);
                    c.setInstanceFollowRedirects(true);
                    c.setRequestMethod("GET");
                    c.setRequestProperty("User-Agent", "CW2Phone/" + version + " (Android; in-app updater)");
                    c.setRequestProperty("Accept", "*/*");
                    int code = c.getResponseCode();
                    if (code != HttpURLConnection.HTTP_OK && code != HttpURLConnection.HTTP_PARTIAL) {
                        lastError = label + " HTTP " + code;
                        try { c.disconnect(); } catch (Exception ignored) { }
                        conn = null;
                        continue;
                    }
                    long total = c.getContentLengthLong();
                    if (total <= 0) {
                        String cl = c.getHeaderField("Content-Length");
                        try { total = cl == null ? -1 : Long.parseLong(cl.trim()); } catch (Exception ignored) { total = -1; }
                    }
                    long received = 0;
                    long lastNotify = 0;
                    int lastShown = -100;
                    progress(total > 0 ? 0 : -1, 0, total, label);
                    try (InputStream in = c.getInputStream(); OutputStream out = new FileOutputStream(part)) {
                        byte[] buf = new byte[BUFFER_SIZE];
                        int n;
                        while ((n = in.read(buf)) > 0) {
                            if (!isActive()) {
                                try { c.disconnect(); } catch (Exception ignored) { }
                                part.delete();
                                return;
                            }
                            out.write(buf, 0, n);
                            received += n;
                            int percent = total > 0 ? (int) Math.min(100, received * 100 / total) : -1;
                            long now = SystemClock.uptimeMillis();
                            boolean due = percent < 0
                                    ? (now - lastNotify >= 400)
                                    : (percent >= 100 || percent - lastShown >= 2 || now - lastNotify >= 600);
                            if (due) {
                                progress(percent, received, total, label);
                                lastNotify = now;
                                lastShown = percent;
                            }
                        }
                    }
                    try { c.disconnect(); } catch (Exception ignored) { }
                    conn = null;
                    if (!isActive()) { part.delete(); return; }
                    if (total > 0 && received != total) {
                        lastError = label + " 下载不完整（" + received + "/" + total + " 字节）";
                        part.delete();
                        continue;
                    }
                    if (received <= 0) {
                        lastError = label + " 返回了空文件";
                        part.delete();
                        continue;
                    }
                    String invalid = validateApk(part.getAbsolutePath());
                    if (invalid != null) {
                        lastError = label + " " + invalid;
                        part.delete();
                        continue;
                    }
                    if (target.exists()) target.delete();
                    if (!part.renameTo(target)) {
                        // 极少数文件系统 rename 失败：退回复制
                        try (InputStream in = new java.io.FileInputStream(part); OutputStream out = new FileOutputStream(target)) {
                            byte[] buf = new byte[BUFFER_SIZE];
                            int n;
                            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                        }
                        part.delete();
                    }
                    downloaded = true;
                    Log.i(TAG, "下载完成：" + label + " → " + target.getAbsolutePath() + "（" + target.length() + " 字节）");
                    progress(100, target.length(), target.length(), label);
                    finish(true, target.getAbsolutePath(), "下载完成，APK 校验通过");
                    return;
                } catch (Exception e) {
                    if (!isActive()) { part.delete(); return; }
                    lastError = label + " " + e.getClass().getSimpleName()
                            + (e.getMessage() == null ? "" : "（" + e.getMessage() + "）");
                    Log.w(TAG, "下载源失败：" + lastError);
                    try { if (conn != null) conn.disconnect(); } catch (Exception ignored) { }
                    conn = null;
                    if (!downloaded) part.delete();
                }
            }
            if (isActive()) {
                finish(false, "", "下载失败：" + (lastError.isEmpty() ? "所有下载源均不可用" : lastError));
            }
        }

        /** 校验下载的 APK：必须是可解析的安装包且包名为本应用。返回 null 表示通过，否则返回原因。 */
        private String validateApk(String path) {
            try {
                PackageManager pm = context.getPackageManager();
                PackageInfo info = pm.getPackageArchiveInfo(path, 0);
                if (info == null) return "下载的文件不是有效的 APK";
                if (!context.getPackageName().equals(info.packageName)) {
                    return "下载的 APK 包名不匹配（" + info.packageName + "）";
                }
                return null;
            } catch (Exception e) {
                return "APK 校验失败（" + e.getClass().getSimpleName() + "）";
            }
        }
    }
}

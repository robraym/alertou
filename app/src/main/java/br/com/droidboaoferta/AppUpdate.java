package br.com.droidboaoferta;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Atualização automática pelo GitHub Releases, no mesmo padrão do Falaí:
 * a Release mais recente de robraym/alertou traz o asset alertou.apk e a tag
 * v<versão>-apk.<versionCode> (ex.: v1.1-apk.2).
 */
final class AppUpdate {
    static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private static boolean checking;

    interface Callback {
        void onResult(AppUpdate update, Exception error);
    }

    private static final String REPOSITORY = "robraym/alertou";
    private static final String APK_NAME = "alertou.apk";
    private static final Pattern VERSION_TAG =
            Pattern.compile("v([0-9]+(?:\\.[0-9]+){1,3})-apk\\.([1-9][0-9]{0,9})");

    final String versionName;
    final long versionCode;
    final Uri download;
    final long size;
    final String sha256;

    AppUpdate(String versionName, long versionCode, Uri download, long size, String sha256) {
        this.versionName = versionName;
        this.versionCode = versionCode;
        this.download = download;
        this.size = size;
        this.sha256 = sha256;
    }

    boolean isNewerThanInstalled() {
        return versionCode > BuildConfig.VERSION_CODE;
    }

    /** Verifica a Release mais recente respeitando o intervalo do UpdateCheckPolicy. */
    static synchronized void check(Context context, Callback callback) {
        if (checking) return;
        checking = true;
        Context app = context.getApplicationContext();
        Handler main = new Handler(Looper.getMainLooper());
        IO.execute(() -> {
            AppUpdate result = null;
            Exception failure = null;
            try {
                result = checkBlocking(app);
            } catch (Exception error) {
                failure = error;
            }
            AppUpdate found = result;
            Exception error = failure;
            synchronized (AppUpdate.class) { checking = false; }
            main.post(() -> callback.onResult(found, error));
        });
    }

    private static AppUpdate checkBlocking(Context app) throws IOException {
        SharedPreferences gate = app.getSharedPreferences("update_checks", Context.MODE_PRIVATE);
        long now = System.currentTimeMillis(), next = gate.getLong("next_allowed", 0);
        if (now < next) return null;
        // Reserva o intervalo antes de qualquer rede, inclusive se a requisição falhar.
        if (!gate.edit().putLong("next_allowed", now + UpdateCheckPolicy.INTERVAL_MS)
                .putBoolean("server_limit", false).commit())
            throw new IOException("Unable to persist update check interval");
        URL endpoint = new URL("https://api.github.com/repos/" + REPOSITORY + "/releases/latest");
        HttpURLConnection connection = (HttpURLConnection) endpoint.openConnection();
        try {
            connection.setConnectTimeout(10000);
            connection.setReadTimeout(10000);
            connection.setInstanceFollowRedirects(false);
            connection.setRequestProperty("Accept", "application/vnd.github+json");
            connection.setRequestProperty("User-Agent", "Alertou/" + BuildConfig.VERSION_NAME);
            int status = connection.getResponseCode();
            long received = System.currentTimeMillis();
            String remaining = connection.getHeaderField("x-ratelimit-remaining");
            boolean limited = UpdateCheckPolicy.limited(status, remaining);
            long allowed = UpdateCheckPolicy.nextAllowed(received, status, remaining,
                    connection.getHeaderField("x-ratelimit-reset"),
                    connection.getHeaderField("retry-after"),
                    connection.getHeaderFieldDate("Date", 0));
            if (!gate.edit().putLong("next_allowed", allowed)
                    .putBoolean("server_limit", limited).commit())
                throw new IOException("Unable to persist update check backoff");
            if (status == 403 || status == 429) return null;
            if (status == HttpURLConnection.HTTP_NOT_FOUND) {
                rememberCheck(gate);
                return null;
            }
            if (status != HttpURLConnection.HTTP_OK)
                throw new IOException("GitHub release status " + status);
            try (InputStream input = connection.getInputStream()) {
                ByteArrayOutputStream body = new ByteArrayOutputStream();
                byte[] bytes = new byte[4096];
                for (int count; (count = input.read(bytes)) != -1; ) {
                    if (body.size() + count > 262144)
                        throw new IOException("GitHub release response too large");
                    body.write(bytes, 0, count);
                }
                AppUpdate update;
                try {
                    update = readRelease(new JSONObject(
                            new String(body.toByteArray(), StandardCharsets.UTF_8)));
                } catch (org.json.JSONException error) {
                    throw new IOException("Invalid GitHub release response", error);
                }
                rememberCheck(gate);
                return update;
            }
        } finally {
            connection.disconnect();
        }
    }

    private static void rememberCheck(SharedPreferences gate) {
        gate.edit().putLong("last_checked", System.currentTimeMillis()).apply();
    }

    private static AppUpdate readRelease(JSONObject release) {
        String tag = release.optString("tag_name");
        Matcher version = VERSION_TAG.matcher(tag);
        JSONArray assets = release.optJSONArray("assets");
        if (!version.matches() || release.optBoolean("draft")
                || release.optBoolean("prerelease") || assets == null) return null;
        long code = Long.parseLong(version.group(2));
        if (code > Integer.MAX_VALUE) return null;
        for (int index = 0; index < assets.length(); index++) {
            JSONObject asset = assets.optJSONObject(index);
            if (asset == null || !APK_NAME.equals(asset.optString("name"))
                    || !"uploaded".equals(asset.optString("state"))
                    || asset.optLong("size") <= 0
                    || asset.optLong("size") > ApkUpdatePolicy.MAX_BYTES) continue;
            Uri download = Uri.parse("https://github.com/" + REPOSITORY + "/releases/download/")
                    .buildUpon().appendPath(tag).appendPath(asset.optString("name")).build();
            String digest = asset.isNull("digest") ? "" : asset.optString("digest", "");
            return new AppUpdate(version.group(1), code, download, asset.optLong("size"),
                    ApkUpdatePolicy.normalizeDigest(digest));
        }
        return null;
    }
}

package com.gentv.tv;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import org.json.JSONObject;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URI;
import java.io.*;
import java.util.Locale;

/** Small foreground-only client for the GenTV API; optional Umeng metrics are separate. */
final class TvCloud {
    /** Empty in builds without a configured GenTV API; every cloud feature is then off. */
    static final String BASE = BuildConfig.API_BASE_URL;
    private static final int MAX_RELEASE_NOTES_LENGTH = 8192;
    static final int DOWNLOAD_READ_TIMEOUT_MS = 30000;
    static final java.util.concurrent.ExecutorService IO = java.util.concurrent.Executors.newSingleThreadExecutor();
    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("gentv-cloud", Context.MODE_PRIVATE); }
    static boolean enabled() { return !BASE.isEmpty(); }
    static HttpURLConnection open(String url) throws IOException {
        if (!enabled() || !url.startsWith(BASE)) throw new IOException("Unexpected API address");
        HttpURLConnection c = TvHttp.open(new URL(url));
        c.setConnectTimeout(8000); c.setReadTimeout(15000); c.setInstanceFollowRedirects(false);
        c.setRequestProperty("User-Agent", "GenTV/" + BuildConfig.VERSION_NAME);
        return c;
    }
    static JSONObject json(String path) throws Exception {
        return readJson(open(BASE + path), null, "HTTP ");
    }
    private static JSONObject readJson(HttpURLConnection connection, UpdateCheck check, String errorPrefix) throws Exception {
        try (HttpResponse response = new HttpResponse(connection)) {
            if (check != null) check.attach(connection);
            int status = response.status();
            if (status != 200) throw new HttpStatusException(status, errorPrefix + status);
            return new JSONObject(new String(read(response.takeBody(), 65536), java.nio.charset.Charset.forName("UTF-8")));
        } finally {
            if (check != null) check.detach();
            connection.disconnect();
        }
    }
    static JSONObject updateManifest(Context context) throws Exception {
        return updateManifest(context, null);
    }
    static JSONObject updateManifest(Context context, UpdateCheck check) throws Exception {
        if (!enabled()) throw new IOException("Update service is not configured");
        if (!BuildConfig.UPDATE_FALLBACK_URL.equals("https://raw.githubusercontent.com/Elaine-Lynn/GenTV/update-manifest/config.json"))
            throw new IOException("Invalid fallback manifest address");
        return UpdateFailover.load(() -> {
            if (check != null) check.throwIfCancelled();
            try {
                JSONObject primary = readJson(open(BASE + "update?platform=tv"), check, "HTTP ");
                validate(primary, context);
                return primary;
            } catch (Exception failure) {
                if (check != null) check.throwIfCancelled();
                android.util.Log.w("GenTV.Update", "Primary update manifest failed", failure);
                throw failure;
            }
        }, () -> {
            if (check != null) check.throwIfCancelled();
            android.util.Log.w("GenTV.Update", "Primary manifest failed; requesting GitHub backup once");
            return backupUpdateManifest(context, check);
        });
    }
    static JSONObject backupUpdateManifest(Context context) throws Exception {
        return backupUpdateManifest(context, null);
    }
    private static JSONObject backupUpdateManifest(Context context, UpdateCheck check) throws Exception {
        if (!BuildConfig.UPDATE_FALLBACK_URL.equals("https://raw.githubusercontent.com/Elaine-Lynn/GenTV/update-manifest/config.json"))
            throw new IOException("Invalid backup URL");
        // The download proxies first, GitHub itself last. Whatever a route returns must still pass validate():
        // this package, a GitHub asset of this repository and this app's own signing certificate.
        Exception last = null;
        for (String route : GitHubMirrors.routes(BuildConfig.UPDATE_FALLBACK_URL)) {
            if (check != null) check.throwIfCancelled();
            HttpURLConnection connection = external(route);
            try {
                JSONObject fallback = readJson(connection, check, "GitHub update HTTP ");
                validate(fallback, context);
                if (!fallback.getString("url").startsWith("https://github.com/Elaine-Lynn/GenTV/releases/download/"))
                    throw new IOException("Backup must use a GitHub asset");
                return fallback;
            } catch (Exception failure) {
                if (check != null) check.throwIfCancelled();
                android.util.Log.w("GenTV.Update", "Backup manifest route failed: " + route, failure);
                last = failure;
            }
        }
        throw last;
    }
    /** Where to download an update from, in order: the proxies before a GitHub asset, or the server alone. */
    static java.util.List<String> updateRoutes(String url) throws IOException {
        if (!allowedUpdateUrl(url)) throw new IOException("Unexpected update URL");
        return GitHubMirrors.routes(url);
    }
    static HttpURLConnection external(String url) throws IOException {
        URL parsed = new URL(url);
        if (!"https".equalsIgnoreCase(parsed.getProtocol()) || parsed.getUserInfo() != null
                || (parsed.getPort() != -1 && parsed.getPort() != 443)) throw new IOException("Invalid update host");
        HttpURLConnection connection = TvHttp.open(parsed);
        connection.setConnectTimeout(8000); connection.setReadTimeout(15000);
        connection.setInstanceFollowRedirects(false);
        connection.setRequestProperty("User-Agent", "GenTV/" + BuildConfig.VERSION_NAME);
        return connection;
    }
    static boolean allowedUpdateUrl(String url) {
        if (enabled() && url.startsWith(BASE + "releases/")
                && url.substring((BASE + "releases/").length()).matches("[A-Za-z0-9._-]+\\.apk")) return true;
        return url.matches("https://github\\.com/Elaine-Lynn/GenTV/releases/download/"
                + "v[0-9]+\\.[0-9]+\\.[0-9]+/gentv-tv-(?:[0-9]+\\.[0-9]+\\.[0-9]+|v[0-9]+\\.[0-9]+\\.[0-9]+-code[0-9]+)\\.apk");
    }
    static HttpURLConnection openUpdate(String url) throws IOException {
        if (GitHubMirrors.isMirror(url)) {
            // A proxy serves the asset itself; it may not redirect anywhere (external() follows no redirects).
            String asset = GitHubMirrors.unwrap(url);
            if (!asset.startsWith("https://github.com/") || !allowedUpdateUrl(asset)) throw new IOException("Unexpected update URL");
            HttpURLConnection connection = external(url);
            connection.setReadTimeout(DOWNLOAD_READ_TIMEOUT_MS);
            return connection;
        }
        if (!allowedUpdateUrl(url)) throw new IOException("Unexpected update URL");
        if (url.startsWith(BASE + "releases/")) {
            HttpURLConnection connection = open(url);
            connection.setReadTimeout(DOWNLOAD_READ_TIMEOUT_MS);
            return connection;
        }
        return followGithubRelease(url);
    }
    private static HttpURLConnection followGithubRelease(String url) throws IOException {
        for (int hop = 0; hop < 4; hop++) {
            URI uri;
            try { uri = URI.create(url); } catch (IllegalArgumentException bad) { throw new IOException("Invalid redirect", bad); }
            String host = uri.getHost();
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getUserInfo() != null
                    || (uri.getPort() != -1 && uri.getPort() != 443)
                    || !("github.com".equalsIgnoreCase(host)
                    || "release-assets.githubusercontent.com".equalsIgnoreCase(host)
                    || "objects.githubusercontent.com".equalsIgnoreCase(host)))
                throw new IOException("Unexpected update redirect");
            HttpURLConnection connection = external(url);
            connection.setReadTimeout(DOWNLOAD_READ_TIMEOUT_MS);
            boolean handedOff = false;
            String location;
            try {
                int status = connection.getResponseCode();
                if (status == 200) {
                    handedOff = true;
                    return connection;
                }
                HttpResponse.discard(connection, status);
                location = connection.getHeaderField("Location");
                if ((status != 301 && status != 302 && status != 303 && status != 307 && status != 308)
                        || location == null) throw new HttpStatusException(status, "Update download HTTP " + status);
            } finally {
                if (!handedOff) connection.disconnect();
            }
            try { url = uri.resolve(location).toString(); }
            catch (IllegalArgumentException bad) { throw new IOException("Invalid update redirect", bad); }
        }
        throw new IOException("Too many update redirects");
    }
    static byte[] read(InputStream in, int limit) throws IOException {
        try (InputStream source = in; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192]; int n;
            while ((n = source.read(buf)) != -1) { if (out.size() + n > limit) throw new IOException("Response too large"); out.write(buf, 0, n); }
            return out.toByteArray();
        }
    }
    static void validate(JSONObject update, Context context) throws Exception {
        promptLevel(update);
        long version=update.getLong("versionCode");
        if (!context.getPackageName().equals(update.getString("packageName"))) throw new IOException("Wrong package");
        String url=update.getString("url");
        if (!allowedUpdateUrl(url) || !update.getString("sha256").matches("[a-fA-F0-9]{64}"))
            throw new IOException("Invalid release");
        if (url.startsWith("https://github.com/")) {
            String name = update.getString("versionName");
            String prefix = "https://github.com/Elaine-Lynn/GenTV/releases/download/v" + name + "/";
            if (!name.matches("[0-9]+\\.[0-9]+\\.[0-9]+") || !(url.equals(prefix + "gentv-tv-" + name + ".apk")
                    || url.equals(prefix + "gentv-tv-v" + name + "-code" + version + ".apk")))
                throw new IOException("GitHub release name mismatch");
        }
        if (update.optLong("sizeBytes", 0) < 0 || update.optLong("sizeBytes", 0) > UpdatePackage.MAX_APK_BYTES)
            throw new IOException("Invalid release size");
        if (!UpdatePolicy.compatible(BuildConfig.VERSION_CODE, version, update.optInt("minSdk",26), android.os.Build.VERSION.SDK_INT))
            throw new IOException("Unsupported Android");
        String certificate=update.optString("signingCertificateSha256", "");
        if (!certificate.equalsIgnoreCase(UpdatePackage.certificate(context))) throw new IOException("Incompatible signing certificate");
    }
    /** This device's prompt level for the manifest (UpdatePolicy); throws for an inconsistent policy. */
    static int promptLevel(JSONObject update) throws org.json.JSONException {
        return UpdatePolicy.level(update.optString("updatePrompt", ""), BuildConfig.VERSION_CODE,
                update.getLong("versionCode"), update.optLong("minSupportedVersionCode", 0), update.optBoolean("forceUpdate", false));
    }

    /** Optional display text from whichever manifest passed validation. */
    static String releaseNotes(JSONObject update, Locale locale) {
        JSONObject notes = update.optJSONObject("releaseNotes");
        if (notes == null) return "";
        boolean chinese = locale != null && "zh".equals(locale.getLanguage());
        String preferred = noteText(notes.opt(chinese ? "zh" : "en"));
        return preferred.isEmpty() ? noteText(notes.opt(chinese ? "en" : "zh")) : preferred;
    }

    private static String noteText(Object value) {
        if (!(value instanceof String)) return "";
        String text = ((String) value).replace("\r\n", "\n").replace('\r', '\n')
                .replace('\u0085', '\n').replace('\u2028', '\n').replace('\u2029', '\n');
        int start = 0, end = text.length();
        while (start < end && noteWhitespace(text.charAt(start))) start++;
        while (end > start && noteWhitespace(text.charAt(end - 1))) end--;
        if (end - start <= MAX_RELEASE_NOTES_LENGTH) return text.substring(start, end);
        int cutoff = start + MAX_RELEASE_NOTES_LENGTH - 1;
        if (Character.isHighSurrogate(text.charAt(cutoff - 1))) cutoff--;
        return text.substring(start, cutoff) + "…";
    }

    private static boolean noteWhitespace(char c) {
        return Character.isWhitespace(c) || Character.isSpaceChar(c);
    }

    static boolean required(Context context) {
        // A mandatory policy is a bounded lease: a broken/revoked release cannot lock an offline TV forever.
        return prefs(context).getLong("requiredUntil",0)>System.currentTimeMillis()
                && prefs(context).getLong("requiredVersion",0)>BuildConfig.VERSION_CODE;
    }
    /** A newer release is known: the settings button and the Software update item carry a red dot. */
    static boolean updateAvailable(Context context) {
        return enabled() && prefs(context).getLong("availableVersion", 0) > BuildConfig.VERSION_CODE;
    }
    static void remember(Context context, JSONObject update) throws Exception {
        validate(update,context);
        rememberValidated(context, update.getLong("versionCode"), promptLevel(update), update.getString("sha256"));
    }
    static void rememberValidated(Context context, long latest, int level) {
        rememberValidated(context, latest, level, null);
    }
    static synchronized void rememberValidated(Context context, long latest, int level, String hash) {
        boolean required = level == UpdatePolicy.FORCE;
        boolean newer = latest > BuildConfig.VERSION_CODE;
        SharedPreferences cached = prefs(context);
        SharedPreferences.Editor edit = cached.edit();
        if (cached.contains("pendingVersion") && (!newer || cached.getLong("pendingVersion", 0) != latest
                || (hash != null && !hash.equalsIgnoreCase(cached.getString("pendingHash", ""))))) {
            edit.remove("pendingVersion").remove("pendingHash");
        }
        edit.putLong("requiredVersion", required ? latest : 0)
                .putLong("requiredUntil", required ? System.currentTimeMillis() + 86400000L : 0)
                .putLong("availableVersion", newer ? latest : 0)
                .putString("availableHash", hash)
                .putInt("promptLevel", level)
                .putInt("updateFailures", 0)
                .putLong("updateSuccess", System.currentTimeMillis()).apply();
        // Any previous deferred prompt described the old manifest.
        promptPending = false;
    }

    /** Serialize download publication with manifest replacement, including same-version APK replacements. */
    static synchronized boolean savePending(Context context, UpdatePackage target) throws IOException {
        if (!target.matchesPolicy(context)) return false;
        if (!prefs(context).edit().putLong("pendingVersion", target.version).putString("pendingHash", target.hash).commit())
            throw new IOException("Cannot save pending update");
        return true;
    }

    static synchronized void discardPending(Context context, UpdatePackage target) {
        if (target.isPending(context)) prefs(context).edit().remove("pendingHash").remove("pendingVersion").apply();
    }
    /** "Don't remind me about this version": automatic checks stop prompting for it; the red dot stays. */
    static void skip(Context context, long version) {
        prefs(context).edit().putLong("skippedVersion", version).apply();
    }
    private static int bootCount(Context context) {
        if (android.os.Build.VERSION.SDK_INT < 24) return -1;
        return OpenOnStart.bootCount(context);
    }
    /** Records an automatic prompt so a persistent level waits for the next boot. */
    private static void prompted(Context context) {
        long uptime = android.os.SystemClock.elapsedRealtime();
        prefs(context).edit().putInt("promptBootCount", bootCount(context)).putLong("promptUptime", uptime)
                .putLong("promptBootStart", System.currentTimeMillis() - uptime).apply();
    }
    /** A persistent release has not been offered since this boot started. */
    private static boolean bootPromptDue(Context context) {
        SharedPreferences p = prefs(context);
        long uptime = android.os.SystemClock.elapsedRealtime();
        return UpdatePolicy.promptsAtBoot(p.getInt("promptLevel", UpdatePolicy.STANDARD), BuildConfig.VERSION_CODE,
                p.getLong("availableVersion", 0))
                && UpdatePolicy.rebooted(bootCount(context), p.getInt("promptBootCount", -1), uptime,
                p.getLong("promptUptime", -1), System.currentTimeMillis() - uptime, p.getLong("promptBootStart", 0));
    }
    /** Main-thread state. A replacement Home can consume the result as soon as it gains focus. */
    private static boolean promptPending;

    private static boolean autoUpdatePrompts(Context context) {
        return Config.autoUpdatePrompts(context.getSharedPreferences(Config.SETTINGS_NAME, Context.MODE_PRIVATE));
    }
    static boolean mayShowUpdate(Context context, boolean automatic) {
        return !automatic || required(context) || autoUpdatePrompts(context);
    }
    /** A fresh manifest supersedes any cached requirement. */
    static boolean mayPromptForLevel(Context context, int level) {
        return level == UpdatePolicy.FORCE || autoUpdatePrompts(context);
    }
    static boolean shouldPrompt(Context context, long latest, int level) {
        return mayPromptForLevel(context, level) && UpdatePolicy.prompts(level, BuildConfig.VERSION_CODE,
                latest, prefs(context).getLong("skippedVersion", 0));
    }

    private static boolean pendingPromptDue(Context context) {
        if (!promptPending) return false;
        SharedPreferences cached = prefs(context);
        int level = cached.getInt("promptLevel", UpdatePolicy.STANDARD);
        promptPending = level == UpdatePolicy.FORCE ? required(context)
                : shouldPrompt(context, cached.getLong("availableVersion", 0), level);
        return promptPending;
    }

    /** Re-evaluate the policy and the switch after a dialog or a Home rebuild, without a focus timeout. */
    static void onHomeFocused(MainActivity activity) {
        if (!pendingPromptDue(activity)) return;
        prompted(activity);
        openAutomaticUpdate(activity);
    }

    private static void openAutomaticUpdate(MainActivity activity) {
        promptPending = false;
        activity.startActivity(QuickSettingsGlass.from(activity, CloudSettingsActivity.class)
                .putExtra(CloudSettingsActivity.EXTRA_AUTOMATIC_CHECK, true));
    }

    /** A cached requirement takes precedence over the daily interval and retry backoff. */
    static void checkOnHome(MainActivity activity) {
        if (!enabled()) return;
        if (required(activity)) {
            openAutomaticUpdate(activity);
            return;
        }
        if (pendingPromptDue(activity)) {
            if (activity.hasWindowFocus()) onHomeFocused(activity);
            return;
        }
        SharedPreferences cached = prefs(activity);
        long now = System.currentTimeMillis();
        boolean atBoot = autoUpdatePrompts(activity) && bootPromptDue(activity);
        long sinceAttempt = now - cached.getLong("updateAttempt", 0);
        boolean retryPause = UpdatePolicy.retryPaused(sinceAttempt, cached.getInt("updateFailures", 0),
                android.os.SystemClock.elapsedRealtime());
        if ((!atBoot && now - cached.getLong("updateSuccess", 0) < 86400000L) || retryPause) return;
        cached.edit().putLong("updateAttempt", now).apply();
        Context app = activity.getApplicationContext();
        Handler main = new Handler(app.getMainLooper());
        UpdateCheck request = new UpdateCheck();
        IO.execute(() -> {
            try {
                JSONObject update = updateManifest(app, request);
                long latest = update.getLong("versionCode");
                int level = promptLevel(update);
                String hash = update.getString("sha256");
                main.post(() -> {
                    if (!request.acceptResult()) return;
                    rememberValidated(app, latest, level, hash);
                    promptPending = shouldPrompt(app, latest, level);
                    ProductEvents.send(app, "update", "step", "auto_check", "result",
                            latest <= BuildConfig.VERSION_CODE ? "current" : "available",
                            "required", level == UpdatePolicy.FORCE ? 1 : 0, "level", UpdatePolicy.name(level),
                            "prompt", promptPending ? 1 : 0);
                    MainActivity home = SettingsKey.focusedDesktop();
                    if (home != null) home.onUpdateCheckReady();
                });
            } catch (Exception error) {
                main.post(() -> {
                    if (!request.acceptResult()) return;
                    android.util.Log.w("GenTV.Update", "Both update checks failed", error);
                    cached.edit().putInt("updateFailures", cached.getInt("updateFailures", 0) + 1).apply();
                    ProductEvents.send(app, "update", "step", "auto_check", "result", "fail",
                            "reason", ProductEvents.updateReason(error));
                });
            }
        });
    }
}

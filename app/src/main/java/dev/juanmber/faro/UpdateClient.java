package dev.juanmber.faro;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.*;
import java.net.*;
import java.security.*;
import java.util.function.IntConsumer;
import javax.net.ssl.HttpsURLConnection;
import static java.nio.charset.StandardCharsets.UTF_8;

final class UpdateClient {
    private static final String REPO = "JuanMber/Faro";
    private static final String LATEST = "https://api.github.com/repos/" + REPO + "/releases/latest";
    private static final int MAX_APK = 100 * 1024 * 1024;
    private static final String VERSION = "[0-9]{1,6}\\.[0-9]{1,6}\\.[0-9]{1,6}";

    static final class Release {
        final String version, url, hash;
        final long size;

        private Release(String version, String url, String hash, long size) {
            this.version = version;
            this.url = url;
            this.hash = hash;
            this.size = size;
        }
    }

    static boolean newer(String candidate, String installed) throws IOException {
        if (!candidate.matches(VERSION) || !installed.matches(VERSION)) throw new IOException();
        String[] next = candidate.split("\\."), current = installed.split("\\.");
        for (int i = 0; i < 3; i++) {
            int diff = Integer.parseInt(next[i]) - Integer.parseInt(current[i]);
            if (diff != 0) return diff > 0;
        }
        return false;
    }

    static Release parse(String json) throws IOException {
        try {
            JSONObject data = new JSONObject(json);
            String tag = data.getString("tag_name");
            if (data.getBoolean("draft") || data.getBoolean("prerelease") || !tag.matches("v" + VERSION))
                throw new IOException();
            String version = tag.substring(1);
            String file = "Faro-" + version + ".apk";
            String expected = "https://github.com/" + REPO + "/releases/download/" + tag + "/" + file;
            JSONArray assets = data.getJSONArray("assets");
            for (int i = 0; i < assets.length(); i++) {
                JSONObject asset = assets.getJSONObject(i);
                if (!file.equals(asset.getString("name"))) continue;
                String digest = asset.getString("digest");
                long size = asset.getLong("size");
                if (!expected.equals(asset.getString("browser_download_url"))
                        || !digest.matches("sha256:[0-9a-f]{64}") || size <= 0 || size > MAX_APK)
                    throw new IOException();
                return new Release(version, expected, digest.substring(7), size);
            }
            throw new IOException();
        } catch (JSONException e) {
            throw new IOException(e);
        }
    }

    static boolean allowed(URL url) {
        String host = url.getHost();
        return url.getProtocol().equals("https") && url.getUserInfo() == null
                && (url.getPort() == -1 || url.getPort() == 443)
                && (host.equals("api.github.com") || host.equals("github.com")
                    || host.equals("release-assets.githubusercontent.com")
                    || host.equals("objects.githubusercontent.com"));
    }

    private static HttpsURLConnection connect(String address) throws IOException {
        URL url = new URL(address);
        for (int i = 0; i < 5 && allowed(url); i++) {
            HttpsURLConnection http = (HttpsURLConnection) url.openConnection();
            http.setConnectTimeout(12000);
            http.setReadTimeout(20000);
            http.setInstanceFollowRedirects(false);
            http.setUseCaches(false);
            http.setRequestProperty("User-Agent", "Faro-Android");
            int code;
            try {
                code = http.getResponseCode();
                if (code == 200) return http;
                String next = http.getHeaderField("Location");
                if (code < 300 || code >= 400 || next == null) throw new IOException("HTTP " + code);
                url = new URL(url, next);
            } catch (IOException e) {
                http.disconnect();
                throw e;
            }
            http.disconnect();
        }
        throw new IOException();
    }

    static Release latest() throws IOException {
        HttpsURLConnection http = connect(LATEST);
        try (InputStream in = http.getInputStream()) {
            ByteArrayOutputStream data = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) {
                if (data.size() + n > 512 * 1024) throw new IOException();
                data.write(buf, 0, n);
            }
            return parse(new String(data.toByteArray(), UTF_8));
        } finally {
            http.disconnect();
        }
    }

    static void download(Release release, File destination, IntConsumer progress) throws IOException {
        HttpsURLConnection http = connect(release.url);
        try (InputStream in = http.getInputStream();
             OutputStream out = new FileOutputStream(destination)) {
            copyVerified(release, in, out, progress);
        } finally {
            http.disconnect();
        }
    }

    static void copyVerified(Release release, InputStream in, OutputStream out, IntConsumer progress)
            throws IOException {
        MessageDigest sha;
        try { sha = MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException e) { throw new IOException(e); }
        byte[] buf = new byte[65536];
        long total = 0;
        int n, last = -1;
        while ((n = in.read(buf)) != -1) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
            total += n;
            if (total > release.size) throw new IOException();
            sha.update(buf, 0, n);
            out.write(buf, 0, n);
            int pct = (int)(100 * total / release.size);
            if (pct != last) progress.accept(pct);
            last = pct;
        }
        if (total != release.size) throw new EOFException();
        StringBuilder hash = new StringBuilder();
        for (byte b : sha.digest()) {
            hash.append(Character.forDigit((b & 255) >>> 4, 16)).append(Character.forDigit(b & 15, 16));
        }
        if (!release.hash.contentEquals(hash)) throw new SecurityException("SHA-256");
    }
}

package dev.juanmber.faro;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.*;
import java.net.*;
import java.security.*;
import java.util.function.IntConsumer;
import javax.net.ssl.HttpsURLConnection;
import static java.nio.charset.StandardCharsets.UTF_8;

final class UpdateClient {
    private static final String BASE = "https://raw.githubusercontent.com/JuanMber/Faro/updates/";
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
            String version = data.getString("version");
            String digest = data.getString("sha256");
            long size = data.getLong("size");
            if (!version.matches(VERSION) || !digest.matches("[0-9a-f]{64}")
                    || size <= 0 || size > MAX_APK) throw new IOException();
            // The manifest cannot redirect the app to an arbitrary host or path.
            return new Release(version, BASE + "Faro-" + version + ".apk", digest, size);
        } catch (JSONException e) {
            throw new IOException(e);
        }
    }

    private static HttpsURLConnection connect(String address) throws IOException {
        HttpsURLConnection http = (HttpsURLConnection) new URL(address).openConnection();
        http.setConnectTimeout(12000);
        http.setReadTimeout(20000);
        http.setInstanceFollowRedirects(false);
        http.setUseCaches(false);
        http.setRequestProperty("User-Agent", "Faro-Android");
        try {
            int code = http.getResponseCode();
            if (code != 200) throw new IOException("HTTP " + code);
            return http;
        } catch (IOException e) {
            http.disconnect();
            throw e;
        }
    }

    static Release latest() throws IOException {
        HttpsURLConnection http = connect(BASE + "latest.json");
        try (InputStream in = http.getInputStream()) {
            ByteArrayOutputStream data = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) {
                if (data.size() + n > 4096) throw new IOException();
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

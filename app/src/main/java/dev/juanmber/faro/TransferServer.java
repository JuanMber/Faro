package dev.juanmber.faro;

import java.io.*;
import java.net.*;
import java.security.SecureRandom;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.zip.*;

import static java.nio.charset.StandardCharsets.*;

final class TransferServer implements Closeable {
    private final ServerSocket listener;
    private final Set<Socket> clients = ConcurrentHashMap.newKeySet();
    private final ThreadPoolExecutor pool = new ThreadPoolExecutor(
            0, 6, 30, TimeUnit.SECONDS, new SynchronousQueue<>());
    private final List<SharedFile> files;
    private final byte[] page;
    private final String base;
    private final String host;
    private final AtomicLong lastUse = new AtomicLong(System.nanoTime());
    final AtomicLong bytes = new AtomicLong();
    final AtomicInteger active = new AtomicInteger();
    volatile String status = "Esperando al otro dispositivo";

    TransferServer(Inet4Address address, List<SharedFile> files, String template) throws IOException {
        this.files = new ArrayList<>(files);
        byte[] random = new byte[24];
        new SecureRandom().nextBytes(random);
        base = "/" + Base64.getUrlEncoder().withoutPadding().encodeToString(random) + "/";
        page = render(template).getBytes(UTF_8);
        listener = new ServerSocket(0, 12, address);
        host = address.getHostAddress() + ":" + listener.getLocalPort();
        new Thread(this::accept, "faro-http").start();
    }

    String url() { return "http://" + host + base; }

    boolean expired() {
        return listener.isClosed() || System.nanoTime() - lastUse.get() > TimeUnit.MINUTES.toNanos(15);
    }

    private void touch() { lastUse.set(System.nanoTime()); }

    private void accept() {
        try {
            while (!listener.isClosed()) {
                Socket s = listener.accept();
                clients.add(s);
                try {
                    pool.execute(() -> {
                        try (Socket client = s) {
                            client.setSoTimeout(10000);
                            serve(client);
                        } catch (IOException | RuntimeException ignored) {
                            // A browser can cancel speculative connections at any time.
                        } finally {
                            clients.remove(s);
                        }
                    });
                } catch (RejectedExecutionException full) {
                    clients.remove(s);
                    s.close();
                }
            }
        } catch (IOException ignored) {
            close();
        }
    }

    @Override public void close() {
        try { listener.close(); } catch (IOException ignored) {}
        pool.shutdownNow();
        for (Socket s : clients) {
            try { s.close(); } catch (IOException ignored) {}
        }
    }

    private String render(String html) {
        StringBuilder rows = new StringBuilder();
        for (int i = 0; i < files.size(); i++) {
            SharedFile f = files.get(i);
            String safe = f.name.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                    .replace("\"", "&quot;").replace("'", "&#39;");
            rows.append("<a class='file' download='").append(safe).append("' href='")
                .append(i).append("'><span><bdi>")
                .append(safe).append("</bdi><small>").append(SharedFile.sizeText(f.size))
                .append("</small></span><strong>Descargar</strong></a>");
        }
        return html.replace("{{count}}", SharedFile.countText(files.size()))
                .replace("{{zip}}", files.size() > 1 ?
                        "<a class='all' download='Faro.zip' href='todos.zip'>Descargar todo en ZIP</a>" : "")
                .replace("{{rows}}", rows);
    }

    private static void headers(OutputStream out, String code, long length, String extra) throws IOException {
        String size = length < 0 ? "Transfer-Encoding: chunked" : "Content-Length: " + length;
        out.write(("HTTP/1.1 " + code + "\r\nConnection: close\r\nCache-Control: private, no-store\r\n"
                + "Referrer-Policy: no-referrer\r\nX-Content-Type-Options: nosniff\r\n"
                + "Content-Security-Policy: default-src 'none'; style-src 'unsafe-inline'; frame-ancestors 'none'\r\n"
                + size + "\r\n" + extra + "\r\n").getBytes(US_ASCII));
        out.flush();
    }

    private void serve(Socket client) throws IOException {
        InputStream in = new BufferedInputStream(client.getInputStream());
        OutputStream out = new BufferedOutputStream(client.getOutputStream(), 65536);
        StringBuilder req = new StringBuilder();
        while (true) {
            int c = in.read();
            if (c < 0 || req.length() >= 16384) return;
            req.append((char)c);
            if (c == '\n' && req.length() >= 4 && req.substring(req.length()-4).equals("\r\n\r\n")) break;
        }
        String[] lines = req.toString().split("\r\n");
        String[] parts = lines[0].split(" ");
        boolean head = parts[0].equals("HEAD");
        String range = null, authority = null;
        for (int i = 1; i < lines.length; i++) {
            int colon = lines[i].indexOf(':');
            if (colon < 1) return;
            String value = lines[i].substring(colon + 1).trim();
            if (lines[i].regionMatches(true, 0, "Host:", 0, 5)) authority = value;
            if (lines[i].regionMatches(true, 0, "Range:", 0, 6)) range = value;
        }
        // Some messaging apps omit the last slash. Restore it for relative download links.
        if (parts.length == 3 && host.equals(authority) && base.equals(parts[1] + "/")
                && (head || parts[0].equals("GET"))) {
            headers(out, "302 Found", 0, "Location: " + base + "\r\n");
            return;
        }
        if (parts.length != 3 || !host.equals(authority) || !parts[1].startsWith(base)) {
            headers(out, "404 Not Found", 0, "");
            return;
        }
        if (!head && !parts[0].equals("GET")) {
            headers(out, "405 Method Not Allowed", 0, "Allow: GET, HEAD\r\n");
            return;
        }
        String path = parts[1].substring(base.length());
        if (path.isEmpty()) {
            touch();
            headers(out, "200 OK", page.length, "Content-Type: text/html; charset=utf-8\r\n");
            if (!head) { out.write(page); out.flush(); status = "Página abierta en el navegador"; }
            return;
        }
        boolean zip = path.equals("todos.zip") && files.size() > 1;
        int index = path.matches("[0-9]{1,9}") ? Integer.parseInt(path) : -1;
        if (!zip && (index < 0 || index >= files.size())) {
            headers(out, "404 Not Found", 0, "");
            return;
        }
        touch();
        SharedFile file = zip ? null : files.get(index);
        String name = zip ? "Faro.zip" : file.name;
        long size = zip ? -1 : file.size;
        String meta = "Content-Type: " + (zip ? "application/zip" : "application/octet-stream") + "\r\n"
                + "Content-Disposition: attachment; filename=\"" + name.replaceAll("[^a-zA-Z0-9._ -]", "_")
                + "\"; filename*=UTF-8''" + URLEncoder.encode(name, "UTF-8").replace("+", "%20") + "\r\n";
        long start = 0, length = size;
        boolean partial = size >= 0 && range != null && !head;
        if (size >= 0) meta += "Accept-Ranges: bytes\r\n";
        if (partial) {
            try {
                long[] interval = range(range, size);
                start = interval[0];
                length = interval[1] - start + 1;
                meta += "Content-Range: bytes " + start + "-" + interval[1] + "/" + size + "\r\n";
            } catch (IllegalArgumentException invalid) {
                headers(out, "416 Range Not Satisfiable", 0, "Content-Range: bytes */" + size + "\r\n");
                return;
            }
        }
        if (head) { headers(out, "200 OK", length, meta); return; }

        active.incrementAndGet();
        try {
            if (size < 0) {
                Chunked chunks = new Chunked(out);
                headers(out, "200 OK", -1, meta);
                if (zip) archive(chunks);
                else try (InputStream src = file.source.open()) { copy(src, chunks, -1); }
                chunks.finish();
            } else {
                InputStream stream;
                try { stream = file.source.open(); }
                catch (IOException | RuntimeException e) {
                    headers(out, "503 Service Unavailable", 0, "");
                    throw e;
                }
                try (InputStream src = stream) {
                    skip(src, start);
                    headers(out, partial ? "206 Partial Content" : "200 OK", length, meta);
                    copy(src, out, length);
                }
            }
            out.flush();
            status = "Enviado · " + name;
        } catch (IOException | RuntimeException e) {
            status = "Descarga interrumpida. Vuelve a intentarlo.";
        } finally {
            touch();
            active.decrementAndGet();
        }
    }

    private static long[] range(String header, long size) {
        if (!header.matches("bytes=[0-9]*-[0-9]*") || size == 0) throw new IllegalArgumentException();
        String[] pair = header.substring(6).split("-", -1);
        long first = pair[0].isEmpty() ? Math.max(0, size - Long.parseLong(pair[1])) : Long.parseLong(pair[0]);
        long last = pair[0].isEmpty() || pair[1].isEmpty() ? size - 1
                : Math.min(size - 1, Long.parseLong(pair[1]));
        if (first > last) throw new IllegalArgumentException();
        return new long[]{first, last};
    }

    private void skip(InputStream src, long offset) throws IOException {
        byte[] discard = new byte[65536];
        while (offset > 0) {
            if (listener.isClosed()) throw new IOException();
            long n;
            try { n = src.skip(offset); } catch (IOException pipe) { n = 0; }
            if (n <= 0) n = src.read(discard, 0, (int)Math.min(discard.length, offset));
            if (n <= 0) throw new EOFException();
            offset -= n;
            touch();
        }
    }

    private void copy(InputStream src, OutputStream dest, long left) throws IOException {
        byte[] buffer = new byte[131072];
        while (left != 0) {
            if (listener.isClosed()) throw new IOException();
            int n = src.read(buffer, 0, left < 0 ? buffer.length : (int)Math.min(buffer.length, left));
            if (n < 0 && left < 0) return;
            if (n <= 0) throw new EOFException();
            dest.write(buffer, 0, n);
            if (left > 0) left -= n;
            bytes.addAndGet(n);
            touch();
        }
    }

    private void archive(OutputStream out) throws IOException {
        Set<String> used = new HashSet<>();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            zip.setLevel(Deflater.NO_COMPRESSION);
            for (SharedFile file : files) {
                try (InputStream src = file.source.open()) {
                    zip.putNextEntry(new ZipEntry(SharedFile.uniqueName(file.name, used)));
                    copy(src, zip, file.size);
                    zip.closeEntry();
                }
            }
        }
    }

    // Only send the terminating chunk once every source has been read successfully.
    private static final class Chunked extends OutputStream {
        private final OutputStream dest;
        Chunked(OutputStream dest) { this.dest = dest; }
        @Override public void write(int b) throws IOException { write(new byte[]{(byte)b}); }
        @Override public void write(byte[] b, int off, int len) throws IOException {
            if (len == 0) return;
            dest.write((Integer.toHexString(len) + "\r\n").getBytes(US_ASCII));
            dest.write(b, off, len);
            dest.write('\r'); dest.write('\n');
        }
        void finish() throws IOException { dest.write("0\r\n\r\n".getBytes(US_ASCII)); }
    }
}

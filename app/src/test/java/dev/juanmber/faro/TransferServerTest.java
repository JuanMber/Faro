package dev.juanmber.faro;

import org.junit.*;
import com.google.zxing.*;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import java.net.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import static org.junit.Assert.*;
import static java.nio.charset.StandardCharsets.UTF_8;

public class TransferServerTest {
    private static final long LARGE = 5L * 1024 * 1024 * 1024 + 19;
    private static final byte[] DATA = "Hola, iPad".getBytes(UTF_8);
    private TransferServer server;

    @Before public void start() throws Exception {
        SharedFile.Source source = () -> new ByteArrayInputStream(DATA);
        String template = new String(Files.readAllBytes(Paths.get("src/main/assets/index.html")), UTF_8);
        server = new TransferServer((Inet4Address)InetAddress.getByName("127.0.0.1"), Arrays.asList(
            new SharedFile("Día 1.pdf", DATA.length, source),
            new SharedFile("Día 1.pdf", -1, source),
            new SharedFile("../prueba\r\n.html", 0, () -> new ByteArrayInputStream(new byte[0])),
            new SharedFile("video.mp4", LARGE, () -> new InputStream() {
                long position;
                public int read() { return position < LARGE ? (int)(position++ & 255) : -1; }
                public int read(byte[] b, int off, int len) {
                    if (position == LARGE) return -1;
                    int count = (int)Math.min(LARGE-position, len);
                    for (int i=0; i<count; i++) b[off+i] = (byte)(position+i);
                    position += count;
                    return count;
                }
                public long skip(long n) { position += n; return n; }
            })
        ), template);
    }

    @After public void close() { server.close(); }

    private HttpURLConnection request(String path, String method, String range) throws Exception {
        URL url = new URL(new URL(server.url()),path);
        HttpURLConnection conn = (HttpURLConnection)url.openConnection(Proxy.NO_PROXY);
        conn.setConnectTimeout(2000);
        conn.setReadTimeout(5000);
        conn.setRequestMethod(method);
        if (range != null) conn.setRequestProperty("Range","bytes=" + range);
        return conn;
    }

    private byte[] get(String path, String range) throws Exception {
        try (InputStream in = request(path, "GET", range).getInputStream()) {
            return in.readAllBytes();
        }
    }

    @Test public void pageAndAccessControl() throws Exception {
        String page = new String(get("",null),UTF_8);
        assertTrue(page.contains("Día 1.pdf"));
        assertTrue(page.contains("todos.zip"));
        assertFalse(page.contains("../"));
        assertFalse(page.contains("{{"));
        assertEquals(404, request("/", "GET", null).getResponseCode());
        assertEquals(404, request("4", "GET", null).getResponseCode());
        assertEquals(404, request("/wrong/0", "GET", null).getResponseCode());
        assertEquals(405, request("0", "POST", null).getResponseCode());
    }

    @Test public void wholeEmptyAndUnknown() throws Exception {
        assertArrayEquals(DATA, get("0", null));
        assertArrayEquals(DATA, get("1", "3-"));
        assertEquals(0, get("2",null).length);
        String header = request("0","HEAD",null).getHeaderField("Content-Disposition");
        assertTrue(header.contains("filename*=UTF-8''D%C3%ADa%201.pdf"));
    }

    @Test public void singleRanges() throws Exception {
        assertArrayEquals("Hola".getBytes(UTF_8),get("0","0-3"));
        assertArrayEquals("iPad".getBytes(UTF_8),get("0","-4"));
        assertArrayEquals("iPad".getBytes(UTF_8),get("0","6-"));
        assertArrayEquals(DATA, get("0","0-50"));
        for (String invalid : List.of("1234-", "4-2", "-", "-0", "9-12,7-9","99999999999999999999-"))
            assertEquals(416, request("0","GET",invalid).getResponseCode());
        assertEquals(416,request("2","GET","0-").getResponseCode());
    }

    @Test public void largerThanFourGiB() throws Exception {
        assertEquals(LARGE, request("3","HEAD",null).getContentLengthLong());
        HttpURLConnection conn = request("3","GET",(LARGE-3) + "-");
        assertEquals(206, conn.getResponseCode());
        assertEquals("bytes " + (LARGE-3) + "-" + (LARGE-1) + "/" + LARGE,conn.getHeaderField("Content-Range"));
        assertArrayEquals(new byte[]{16,17,18},conn.getInputStream().readAllBytes());
    }

    @Test public void zipPreservesFilesAndRenamesDuplicates() throws Exception {
        server.close();
        SharedFile f = new SharedFile("vídeo.mov",DATA.length, () -> new ByteArrayInputStream(DATA));
        server = new TransferServer((Inet4Address)InetAddress.getByName("127.0.0.1"),List.of(f,f),"");
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(get("todos.zip",null)))) {
            assertEquals("vídeo.mov",zip.getNextEntry().getName());
            assertArrayEquals(DATA,zip.readAllBytes());
            assertEquals("vídeo (2).mov",zip.getNextEntry().getName());
            assertArrayEquals(DATA,zip.readAllBytes());
            assertNull(zip.getNextEntry());
        }
    }

    @Test public void sessionEndsAndChangesToken() throws Exception {
        String url = server.url();
        server.close();
        assertThrows(IOException.class, () -> get("0", null));
        start();
        assertNotEquals(new URL(url).getPath(), new URL(server.url()).getPath());
    }

    @Test public void resumeAfterInterruption() throws Exception {
        try (InputStream in = request("3","GET",null).getInputStream()) {
            assertEquals(1024, in.readNBytes(1024).length);
        }
        assertArrayEquals(new byte[]{0,1,2},get("3","1024-1026"));
    }

    @Test public void qrOpensTheCurrentSession() throws Exception {
        int w = SessionQr.WIDTH;
        RGBLuminanceSource image = new RGBLuminanceSource(w, w, SessionQr.pixels(server.url()));
        String link = new QRCodeReader().decode(new BinaryBitmap(new HybridBinarizer(image))).getText();
        assertEquals(server.url(), link);
        try (InputStream page = new URL(link).openConnection(Proxy.NO_PROXY).getInputStream()) {
            assertTrue(new String(page.readAllBytes(), UTF_8).contains("4 archivos"));
        }
    }

    @Test public void streamFiveGiB() throws Exception {
        Assume.assumeTrue("Run with FARO_BIG_TEST=1", "1".equals(System.getenv("FARO_BIG_TEST")));
        try (InputStream in = request("3","GET",null).getInputStream()) {
            assertEquals(LARGE,in.transferTo(OutputStream.nullOutputStream()));
        }
    }
}

package dev.juanmber.faro;

import org.junit.*;
import java.io.*;
import java.net.URL;
import java.util.concurrent.atomic.AtomicInteger;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.Assert.*;

public class UpdateClientTest {
    private static final String HASH = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";
    private static final String DATA = """
            {"tag_name":"v1.10.0","draft":false,"prerelease":false,
             "assets":[{"name":"notes.txt"},{"name":"Faro-1.10.0.apk","size":3,
                "browser_download_url":"https://github.com/JuanMber/Faro/releases/download/v1.10.0/Faro-1.10.0.apk",
                "digest":"sha256:HASH"}]}
            """.replace("HASH", HASH);

    @Test public void stableAndNewerOnly() throws Exception {
        UpdateClient.Release release = UpdateClient.parse(DATA);
        assertTrue(UpdateClient.newer(release.version,"1.9.9"));
        assertTrue(UpdateClient.newer("1.1.1","1.1.0"));
        assertFalse(UpdateClient.newer(release.version,"1.10.0"));
        assertFalse(UpdateClient.newer(release.version,"2.0.0"));
        assertThrows(IOException.class, () -> UpdateClient.newer("1.2.0-beta","1.1.0"));
    }

    @Test public void malformedOrUntrustedRelease() {
        for (String invalid : new String[]{ "{}", "{", DATA.replace("false","true"),
                DATA.replace("JuanMber","other"), DATA.replace(HASH,"nope"),
                DATA.replace(".apk",".zip"), DATA.replace("https:","http:"),
                DATA.replace(":3,",":200000000,"), DATA.replace("tag_name","not_a_tag") }) {
            assertThrows(IOException.class, () -> UpdateClient.parse(invalid));
        }
    }

    @Test public void onlyGithubHttps() throws Exception {
        assertTrue(UpdateClient.allowed(new URL("https://release-assets.githubusercontent.com/file")));
        for (String url : new String[]{"http://github.com/", "https://github.com.example.org/",
                "https://github.com:444/", "https://example.org@github.com/", "https://example.org/"})
            assertFalse(UpdateClient.allowed(new URL(url)));
    }

    private static byte[] copy(String data) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        AtomicInteger percent = new AtomicInteger();
        UpdateClient.copyVerified(UpdateClient.parse(DATA),
                new ByteArrayInputStream(data.getBytes(UTF_8)), out, percent::set);
        assertEquals(100, percent.get());
        return out.toByteArray();
    }

    @Test public void verifiedDownload() throws Exception {
        assertArrayEquals("abc".getBytes(UTF_8), copy("abc"));
        assertThrows(SecurityException.class, () -> copy("abd"));
        assertThrows(EOFException.class, () -> copy("ab"));
        assertThrows(IOException.class, () -> copy("abcd"));
    }
}

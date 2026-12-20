package com.ahmtcnmn.agent.watcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Birden fazla nginx log dosyasının izlenmesi (Spring olmadan; gerçek dosyalarla). */
class FileLogWatchersTest {

    private static final List<String> PARSERS = List.of("nginx-access-body", "nginx-access");

    @Test
    void blankAndDuplicatePathsAreSkipped() {
        assertEquals(List.of("/a.log", "/b.log"), FileLogWatchers.normalize(Arrays.asList(" /a.log", "", null, "/b.log", "/a.log")));
    }

    @Test
    void singlePathStillWorks() {
        assertEquals(List.of("/www/wwwlogs/mtmadana.com.log"), FileLogWatchers.normalize(List.of("/www/wwwlogs/mtmadana.com.log")));
    }

    @Test
    void linesFromEveryFileReachHandlerWithTheirOwnSource(@TempDir Path dir) throws Exception {
        Path site = Files.createFile(dir.resolve("mtmadana.com.log"));
        Path api = Files.createFile(dir.resolve("api.mtmadana.com.log"));
        LogLineHandler handler = mock(LogLineHandler.class);
        FileLogWatchers watchers = new FileLogWatchers(List.of(site.toString(), api.toString()), PARSERS, handler);
        watchers.start();
        try {
            // Tailer dosya sonundan başlar: izleme açıldıktan sonra yazılan satırlar gelmeli
            Files.writeString(site, "site-satiri\n", StandardOpenOption.APPEND);
            Files.writeString(api, "api-satiri\n", StandardOpenOption.APPEND);
            verify(handler, timeout(5000)).handle(eq(site.toString()), eq("site-satiri"), eq(PARSERS));
            verify(handler, timeout(5000)).handle(eq(api.toString()), eq("api-satiri"), eq(PARSERS));
            verify(handler, never()).handle(eq(site.toString()), eq("api-satiri"), eq(PARSERS));
        } finally {
            watchers.stop();
        }
    }
}

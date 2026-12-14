package com.ahmtcnmn.agent.inventory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

/** Envanter komutlarını (dpkg-query, ss, dpkg -S) kabuk olmadan, süre sınırıyla çalıştırır. */
final class Shell {

    record Result(int exitCode, String output) {
        boolean ok() {
            return exitCode == 0;
        }
    }

    private static final long TIMEOUT_SECONDS = 60;

    private Shell() {}

    static Result run(String... command) throws IOException, InterruptedException {
        Process p = new ProcessBuilder(command).redirectErrorStream(false).start();
        p.getOutputStream().close();
        // Çıktı süreç bitmeden okunur: büyük çıktıda (dpkg-query) tampon dolup süreç kilitlenmesin
        byte[] out = p.getInputStream().readAllBytes();
        if (!p.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
            p.destroyForcibly();
            throw new IOException(command[0] + " " + TIMEOUT_SECONDS + " saniyede bitmedi");
        }
        return new Result(p.exitValue(), new String(out, StandardCharsets.UTF_8));
    }
}

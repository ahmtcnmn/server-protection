package com.ahmtcnmn.agent.watcher;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;

/**
 * Aynı parser'larla okunan birden fazla log dosyası (ör. her nginx sitesinin ayrı access log'u). Her dosya için ayrı
 * FileLogWatcher açılır; olaylarda kaynak olarak dosya yolu gider. Boş ve tekrar eden yollar atlanır.
 */
public class FileLogWatchers {

    private final List<FileLogWatcher> watchers = new ArrayList<>();

    public FileLogWatchers(List<String> filePaths, List<String> parsers, LogLineHandler handler) {
        for (String path : normalize(filePaths)) {
            watchers.add(new FileLogWatcher(path, parsers, handler));
        }
    }

    static List<String> normalize(List<String> filePaths) {
        Set<String> paths = new LinkedHashSet<>();
        for (String p : filePaths) {
            if (p != null && !p.isBlank()) paths.add(p.trim());
        }
        return List.copyOf(paths);
    }

    @PostConstruct
    public void start() {
        watchers.forEach(FileLogWatcher::start);
    }

    @PreDestroy
    public void stop() {
        watchers.forEach(FileLogWatcher::stop);
    }
}

package br.com.datacomparator;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

final class TableRun {
    private static final DateTimeFormatter TIMESTAMP =
            DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSSxxx", Locale.ROOT);

    private TableRun() {}

    static Summary generate(Config config, Config.Table table, TableComparator comparator,
                            Path runDirectory, String runId) {
        var summary = new Summary(table.name());
        if (!table.enabled()) {
            summary.status = "DESABILITADA";
            return summary;
        }
        long startNanos = System.nanoTime();
        summary.start = TIMESTAMP.format(OffsetDateTime.now());
        Path staging = null;
        var published = new ArrayList<Path>();
        try {
            staging = Files.createTempDirectory(runDirectory, ".gerando-");
            TableOutput.Counts counts;
            try (var output = new TableOutput(config, table, staging, runId)) {
                counts = comparator.compare(table, output, summary);
            }
            // Uma sessão pode ter falhado enquanto a outra fornecia os dados.
            comparator.checkSessions();
            for (Path file : filesIn(staging)) {
                published.add(Files.move(file, runDirectory.resolve(file.getFileName())));
            }
            Files.delete(staging);
            summary.inserts = counts.inserts();
            summary.updates = counts.updates();
            summary.status = summary.inserts > 0 || summary.updates > 0 ? "GERADO" : "SEM_DML";
        } catch (SQLException | IOException | RuntimeException failure) {
            summary.status = "ERRO";
            summary.error = failure.getMessage() == null
                    ? failure.getClass().getSimpleName() : failure.getMessage();
            try {
                for (Path file : published) {
                    Files.deleteIfExists(file);
                }
                if (staging != null && Files.exists(staging)) {
                    for (Path file : filesIn(staging)) {
                        Files.deleteIfExists(file);
                    }
                    Files.delete(staging);
                }
            } catch (IOException cleanup) {
                summary.error += " | Falha ao remover arquivos incompletos: " + cleanup.getMessage();
            }
        } finally {
            summary.end = TIMESTAMP.format(OffsetDateTime.now());
            summary.seconds = String.format(Locale.ROOT, "%.3f", (System.nanoTime() - startNanos) / 1e9);
        }
        return summary;
    }

    private static List<Path> filesIn(Path directory) throws IOException {
        try (var files = Files.list(directory)) {
            return files.toList();
        }
    }
}
